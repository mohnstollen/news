package io.github.mohnstollen.news.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.mohnstollen.news.NewsApp
import io.github.mohnstollen.news.data.SyncException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Podfang: syncs with Nextcloud between the background updates, so the queue and the listening
 * positions are current when changing devices: when the app opens, and shortly after the queue
 * changed or playback paused. Only the sync; the feeds are left to [RefreshWorker].
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as NewsApp).container
        if (!wanted(container.features.podcasts, container.settings.current)) return Result.success()
        return try {
            // A newer request replaces this one; what has begun is still brought to its end.
            val added = withContext(NonCancellable) { container.sync.sync() }
            // Podcasts subscribed on another device have no episodes yet.
            if (added > 0) container.repository.refreshAll()
            Result.success()
        } catch (e: SyncException) {
            // The settings show what went wrong. Only trouble with the connection may pass.
            if (e.cause is IOException && runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
        }
    }

    companion object {
        const val WORK_NAME = "sync"
        private const val MAX_RETRIES = 3

        /** Several changes in a row (sorting the queue, say) are sent together. */
        private const val CHANGE_DELAY_S = 5L

        /** Synced this recently: opening the app does not sync again. */
        private const val FRESH_MS = 30_000L

        private fun wanted(podcasts: Boolean, prefs: io.github.mohnstollen.news.data.Prefs) =
            podcasts && prefs.syncConfigured && prefs.ncAutoSync

        /** The app or its player starts: fetch what other devices did. */
        fun onOpen(context: Context) {
            val last = (context.applicationContext as NewsApp).container.settings.current.lastSync
            if (System.currentTimeMillis() - last in 0 until FRESH_MS) return
            enqueue(context, delaySeconds = 0)
        }

        /** The queue or a listening position changed here: send it soon. */
        fun afterChange(context: Context) = enqueue(context, delaySeconds = CHANGE_DELAY_S)

        /** The user refreshes by hand, so over any network. */
        fun byUser(context: Context) = enqueue(context, delaySeconds = 0, anyNetwork = true)

        private fun enqueue(context: Context, delaySeconds: Long, anyNetwork: Boolean = false) {
            val container = (context.applicationContext as NewsApp).container
            val prefs = container.settings.current
            if (!wanted(container.features.podcasts, prefs)) return
            // "Nur im WLAN" holds for everything automatic.
            val wifiOnly = prefs.autoUpdate && prefs.wifiOnly && !anyNetwork
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .build(),
                )
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
