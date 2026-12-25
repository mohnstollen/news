package io.github.mohnstollen.news

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import androidx.room.Room
import io.github.mohnstollen.news.data.AppDatabase
import io.github.mohnstollen.news.data.Charts
import io.github.mohnstollen.news.data.FeedFetcher
import io.github.mohnstollen.news.data.FullTextExtractor
import io.github.mohnstollen.news.data.GpodderSync
import io.github.mohnstollen.news.data.NcLoginFlow
import io.github.mohnstollen.news.data.Prefs
import io.github.mohnstollen.news.data.Recommender
import io.github.mohnstollen.news.data.Repository
import io.github.mohnstollen.news.data.SettingsStore
import io.github.mohnstollen.news.data.SyncManager
import io.github.mohnstollen.news.data.UpdateChecker
import io.github.mohnstollen.news.data.newHttpClient
import io.github.mohnstollen.news.playback.Downloads
import io.github.mohnstollen.news.playback.SleepTimer
import io.github.mohnstollen.news.widget.PlayerWidgetUpdater
import io.github.mohnstollen.news.work.RefreshWorker
import io.github.mohnstollen.news.work.SyncWorker
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged

class AppContainer(app: Application, val features: AppFeatures) {
    val http = newHttpClient()
    /** For episodes: streams and downloads run for a long time, unlike feed requests. */
    val mediaHttp = http.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val db = Room.databaseBuilder(app, AppDatabase::class.java, "news.db")
        .addMigrations(*AppDatabase.MIGRATIONS)
        .build()
    val settings = SettingsStore(app, Prefs(
        ncFolder = features.syncFolder,
        // Podcasts come out daily or weekly, news hourly.
        recentWindowHours = if (features.podcastWords) 3 * 24 else 3,
    ))
    val repository = Repository(db, FeedFetcher(http), FullTextExtractor(http), settings)
    val sync = SyncManager(http, settings, repository, GpodderSync(app, repository).takeIf { features.podcasts })
    val loginFlow = NcLoginFlow(http, settings, sync, repository, clientName = features.clientName)
    val downloads = Downloads(app, repository, settings)
    val sleepTimer = SleepTimer()
    val recommender = Recommender(http, repository)
    /** Replaced in tests, which must not ask the real servers. */
    var charts = Charts(http, recommender)
        internal set
    val playerWidget = PlayerWidgetUpdater(app, repository, settings)
    val updates = UpdateChecker(http)

    init {
        if (features.podcasts) {
            repository.onNewEpisodes = downloads::enqueueNewEpisodes
            repository.onQueued = downloads::onQueued
            repository.onQueueChanged = { SyncWorker.afterChange(app) }
            // Switching "Downloads nur im WLAN" applies to waiting downloads at once.
            repository.scope.launch {
                settings.flow.map { it.downloadWifiOnly }.distinctUntilChanged().drop(1)
                    .collect { downloads.followNetworkSetting() }
            }
        }
        repository.onFeedDeleting = downloads::deleteFiles
    }
}

/** Base of both apps; the app modules subclass it and choose their [features]. */
open class NewsApp : Application(), ImageLoaderFactory {
    open val features: AppFeatures = AppFeatures.NEWS
    val container: AppContainer by lazy { AppContainer(this, features) }

    /** Covers come over the app's own connection and stay cached for offline use. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { container.http }
        .crossfade(true)
        .respectCacheHeaders(false)
        .build()

    override fun onCreate() {
        super.onCreate()
        RefreshWorker.schedule(this, container.settings.current)
        if (features.podcasts) container.playerWidget.start()
        // Episodes downloaded while this app still played podcasts cannot be used any more.
        if (!features.podcasts) {
            container.repository.scope.launch {
                if (container.repository.articleDao.downloads().isNotEmpty()) container.downloads.deleteAll()
            }
        }
    }
}
