package io.github.mohnstollen.news.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import io.github.mohnstollen.news.data.Chapter
import io.github.mohnstollen.news.data.Chapters
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import io.github.mohnstollen.news.ui.MainActivity
import io.github.mohnstollen.news.ui.container
import io.github.mohnstollen.news.work.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Plays podcast episodes in the background. The media session gives the system notification,
 * lock screen, headset buttons and Bluetooth controls; the app's screens connect through
 * [PlayerConnection]. One episode at a time; its media id is the article id. As a media library
 * it lets Android Auto browse the queue, the inbox and the podcasts ([Library]).
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Database writes, one after the other in the order they were made: a position saved just
     * before the end must not land after "played", which resets it. Not cancelled on destroy,
     * so the last writes still happen.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    /** One thread alone does not keep the order once a write waits for a transaction; this lock (fair) does. */
    private val writeLock = Mutex()

    private fun write(block: suspend () -> Unit) = writes.launch { writeLock.withLock { block() } }
    private var saveJob: Job? = null
    private var sleepJob: Job? = null
    private var endBufferJob: Job? = null

    /** Listening time not yet written to the log: since when, and for which episode. */
    private var listeningSince = 0L
    private var listeningId: Long? = null

    private val repo get() = container.repository

    override fun onCreate() {
        super.onCreate()
        val dataSources = DefaultDataSource.Factory(this, OkHttpDataSource.Factory(container.mediaHttp))
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(dataSources).setLoadErrorHandlingPolicy(NoRetryOnClientError()),
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(SEEK_BACK_MS)
            .setSeekForwardIncrementMs(SEEK_FORWARD_MS)
            .build()
        player.playbackParameters = PlaybackParameters(container.settings.current.playbackSpeed)
        player.addListener(listener)
        // The system's next/previous (lock screen, headset, car) mean episodes.
        val queuePlayer = QueuePlayer(
            player,
            onNext = { main.launch { playNextEpisode() } },
            onPrevious = { main.launch { playPreviousEpisode() } },
        )

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibrarySession.Builder(this, queuePlayer, callback)
            .setSessionActivity(openApp)
            .setMediaButtonPreferences(LockScreenControls.buttons(seekMain()))
            .build()
            .also(::addSession)

        main.launch { container.sleepTimer.mode.collect(::onSleepTimer) }
        // Back where it was: Android may end the service while paused, e.g. to save power.
        main.launch { restoreLastEpisode() }
        // Started without the app's screens (car, headset, widget): what did other devices do?
        SyncWorker.onOpen(this)
        main.launch { repo.remotePlays.collect(::followRemotePlay) }
        // A car showing the queue or the inbox shows them as they change.
        main.launch {
            repo.queueDao.observeIds().distinctUntilChanged().drop(1).collect { ids ->
                session?.notifyChildrenChanged(Library.QUEUE, ids.size, null)
                session?.notifyChildrenChanged(Library.NEW, Library.LIMIT, null)
            }
        }
        // The button layout follows the setting at once, also while playing.
        main.launch {
            container.settings.flow.map { it.lockScreenSeek }.distinctUntilChanged().drop(1).collect { seek ->
                val s = session ?: return@collect
                s.setMediaButtonPreferences(LockScreenControls.buttons(seek))
                s.mediaNotificationControllerInfo?.let {
                    s.setAvailableCommands(it, LockScreenControls.sessionCommands, LockScreenControls.notificationPlayerCommands(seek))
                }
            }
        }
    }

    private fun seekMain() = container.settings.current.lockScreenSeek

    /** The episode loaded last, kept across a restart of the service; gone after "Beenden". */
    private val lastEpisode by lazy { getSharedPreferences("playback", MODE_PRIVATE) }

    private fun rememberEpisode(articleId: Long?) {
        lastEpisode.edit().apply { if (articleId == null) remove(LAST_EPISODE) else putLong(LAST_EPISODE, articleId) }.apply()
    }

    /** The remembered episode, if it is still there and not heard to the end. */
    private suspend fun lastUnfinished(): Pair<MediaItem, Long>? {
        val id = lastEpisode.getLong(LAST_EPISODE, 0).takeIf { it > 0 } ?: return null
        val article = repo.articleDao.byId(id) ?: return null
        if (article.playedAt > 0) return null
        return Episodes.resolve(id.toString(), repo.articleDao, repo.feedDao, endBufferMs())
    }

    /**
     * Loads the remembered episode paused at its place, so app, lock screen and headset can go
     * on with it. Not prepared: nothing is downloaded until "play".
     */
    private suspend fun restoreLastEpisode() {
        val (item, start) = lastUnfinished() ?: return
        val player = session?.player ?: return
        // Something else was asked for in the meantime.
        if (player.mediaItemCount > 0) return
        player.setMediaItem(item, start)
    }

    /**
     * The loaded episode was heard further on another device: go there, or unload it if it was
     * finished. Not while it plays here.
     */
    private suspend fun followRemotePlay(articleId: Long) {
        val article = repo.articleDao.byId(articleId) ?: return
        val player = session?.player ?: return
        if (currentArticleId() != articleId || player.playWhenReady) return
        if (article.playedAt > 0) player.clearMediaItems() else player.seekTo(article.playPosition)
    }

    /** The podcast whose own speed is in effect; null while the app's speed is. */
    private var speedOwner: Long? = null

    /** Each podcast plays at its own speed if it has one, else at the app's. */
    private fun applySpeed(articleId: Long?) {
        main.launch {
            val feed = articleId?.let { repo.articleDao.byId(it) }?.let { repo.feedDao.byId(it.feedId) }
            val own = feed?.playbackSpeed
            speedOwner = feed?.id?.takeIf { own != null }
            val speed = own ?: container.settings.current.playbackSpeed
            val player = session?.player ?: return@launch
            if (player.playbackParameters.speed != speed) player.setPlaybackSpeed(speed)
        }
    }

    /** Episodes played before the current one, the latest last; for "previous episode". */
    private val history = ArrayDeque<Long>()
    private var lastArticleId: Long? = null
    private var goingBack = false

    /** "Next": the next episode of the queue; the current one keeps its place and position. */
    private suspend fun playNextEpisode() {
        val next = repo.nextInQueue(currentArticleId()) ?: return
        playFromQueue(next)
    }

    /**
     * "Previous": a few seconds into an episode, back to the one played before (where it was
     * left); otherwise, or without one, to the start of this one. As most players do.
     */
    private suspend fun playPreviousEpisode() {
        val player = session?.player ?: return
        if (player.currentPosition > RESTART_WINDOW_MS || history.isEmpty()) {
            player.seekTo(0)
            return
        }
        val previous = history.removeLast()
        goingBack = true
        repo.enqueueIfAbsent(previous, next = true, handOn = false)
        playFromQueue(previous)
    }

    private fun onSleepTimer(mode: SleepTimer.Mode?) {
        sleepJob?.cancel()
        val player = session?.player ?: return
        player.volume = 1f
        if (mode !is SleepTimer.Mode.Until) return
        sleepJob = main.launch {
            delay((mode.atElapsed - SystemClock.elapsedRealtime() - SleepTimer.FADE_MS).coerceAtLeast(0))
            // Fade out instead of stopping mid-sentence at full volume.
            val steps = 20
            for (i in 1..steps) {
                player.volume = 1f - i.toFloat() / steps
                delay(SleepTimer.FADE_MS / steps)
            }
            player.pause()
            player.volume = 1f
            container.sleepTimer.cancel()
        }
    }

    /** Loads an episode from the queue and plays it from where it was left. */
    private suspend fun playFromQueue(articleId: Long) {
        val (item, start) = Episodes.resolve(articleId.toString(), repo.articleDao, repo.feedDao, endBufferMs()) ?: return
        val player = session?.player ?: return
        // The episode being replaced keeps its place and listening time, also when it was paused.
        savePosition()
        logListening()
        player.setMediaItem(item, start)
        player.prepare()
        player.play()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    /** The library as a browser sees it: covers it may read. */
    private fun library(browser: MediaSession.ControllerInfo) =
        Library(repo) { cover -> CoverProvider.grantedUri(this, cover, browser.packageName) }

    /**
     * Who may browse the episodes: this app, the car (Android Auto, Android Automotive) and the
     * Google assistants. Others may still control playback, as on the lock screen.
     */
    private fun mayBrowse(session: MediaSession, browser: MediaSession.ControllerInfo): Boolean =
        browser.packageName == packageName || browser.packageName in TRUSTED_BROWSERS ||
            session.isAutoCompanionController(browser) || session.isAutomotiveController(browser)

    /** Swiping the app away stops the service, unless something is playing. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            savePosition()
            stopSelf()
        }
    }

    override fun onDestroy() {
        container.playerWidget.nowPlaying.value = null
        savePosition()
        logListening()
        session?.run {
            player.release()
            release()
        }
        session = null
        main.cancel()
        super.onDestroy()
    }

    private val callback = object : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            if (!mayBrowse(session, browser)) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
            val rootParams = LibraryParams.Builder().setExtras(Library.rootExtras).build()
            return Futures.immediateFuture(LibraryResult.ofItem(library(browser).root(), rootParams))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (!mayBrowse(session, browser)) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
            return main.future {
                val all = library(browser).children(parentId)
                    ?: return@future LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                val from = page.toLong() * pageSize
                val pageItems = if (from >= all.size) emptyList() else all.subList(from.toInt(), minOf(all.size.toLong(), from + pageSize).toInt())
                LibraryResult.ofItemList(pageItems, params)
            }
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            if (!mayBrowse(session, browser)) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
            return main.future {
                library(browser).item(mediaId)?.let { LibraryResult.ofItem(it, null) }
                    ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }
        }

        /** "Play" with nothing loaded (car, headset): where the queue stands. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = main.future {
            // The episode heard last, where it was left; else where the queue stands.
            lastUnfinished()?.let { (item, start) -> return@future MediaSession.MediaItemsWithStartPosition(listOf(item), 0, start) }
            val id = library(controller).forVoice(null) ?: throw IllegalStateException("Nichts zum Abspielen")
            val (item, start) = Episodes.resolve(id.toString(), repo.articleDao, repo.feedDao, endBufferMs())
                ?: throw IllegalStateException("Folge $id hat keine Audiodatei")
            repo.enqueueIfAbsent(id, next = true, handOn = false)
            MediaSession.MediaItemsWithStartPosition(listOf(item), 0, start)
        }

        /** Everyone gets our own commands; the notification (and so the lock screen) its layout. */
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(LockScreenControls.sessionCommands)
            if (session.isMediaNotificationController(controller)) {
                result.setAvailablePlayerCommands(LockScreenControls.notificationPlayerCommands(seekMain()))
                    .setMediaButtonPreferences(LockScreenControls.buttons(seekMain()))
            }
            return result.build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: android.os.Bundle,
        ): ListenableFuture<SessionResult> {
            val player = session.player
            when (customCommand.customAction) {
                LockScreenControls.SEEK_BACK.customAction -> player.seekBack()
                LockScreenControls.SEEK_FORWARD.customAction -> player.seekForward()
                LockScreenControls.NEXT_EPISODE.customAction -> main.launch { playNextEpisode() }
                LockScreenControls.PREVIOUS_EPISODE.customAction -> main.launch { playPreviousEpisode() }
                else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** Controllers only send the article id; the stored episode supplies address and position. */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            // The episode that is being replaced keeps its place and its listening time.
            savePosition()
            logListening()
            return main.future {
                val wanted = mediaItems.getOrNull(startIndex.coerceAtLeast(0))
                    ?: throw IllegalArgumentException("Keine Folge angegeben")
                // A spoken request ("Spiele … auf Podfang") comes as words instead of an id.
                val mediaId = wanted.mediaId.takeIf { it.isNotEmpty() && it != MediaItem.DEFAULT_MEDIA_ID }
                    ?: library(controller).forVoice(wanted.requestMetadata.searchQuery)?.toString()
                    ?: throw IllegalArgumentException("Nichts zum Abspielen gefunden")
                val (item, savedPosition) = Episodes.resolve(mediaId, repo.articleDao, repo.feedDao, endBufferMs())
                    ?: throw IllegalArgumentException("Folge $mediaId hat keine Audiodatei")
                val start = if (startPositionMs == C.TIME_UNSET) savedPosition else startPositionMs
                // What is being listened to is in the queue, at the top if it was not yet there.
                // Not downloaded for that: it is streaming already.
                mediaId.toLongOrNull()?.let { repo.enqueueIfAbsent(it, next = true, handOn = false) }
                MediaSession.MediaItemsWithStartPosition(listOf(item), 0, start)
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = main.future {
            mediaItems.mapNotNull { Episodes.resolve(it.mediaId, repo.articleDao, repo.feedDao)?.first }
                .toMutableList()
        }
    }

    private val listener = object : Player.Listener {
        /** What the widget shows follows playback; not every event changes that. */
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(*WIDGET_EVENTS)) container.playerWidget.nowPlaying.value = NowPlaying.of(player)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            saveJob?.cancel()
            endBufferJob?.cancel()
            if (isPlaying) {
                endBufferJob = main.launch { watchEndBuffer() }
                listeningSince = SystemClock.elapsedRealtime()
                listeningId = currentArticleId()
                saveJob = main.launch {
                    while (isActive) {
                        delay(SAVE_INTERVAL_MS)
                        savePosition()
                        logListening()
                    }
                }
            } else {
                savePosition()
                logListening()
                listeningId = null
                // Paused, not just waiting for data: another device may go on from here.
                if (session?.player?.playWhenReady == false) SyncWorker.afterChange(this@PlaybackService)
            }
        }

        // The length can become known after "ready"; learn it whenever the timeline says it.
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = learnDuration()

        override fun onTracksChanged(tracks: Tracks) {
            val id = currentArticleId() ?: return
            val chapters = id3Chapters(tracks).takeIf { it.isNotEmpty() } ?: return
            write { repo.articleDao.setChaptersIfMissing(id, Chapters.encode(chapters)) }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val now = mediaItem?.mediaId?.toLongOrNull()
            // Without an item ("Beenden") there is nothing to come back to.
            if (now != null || session?.player?.mediaItemCount == 0) rememberEpisode(now)
            if (now != lastArticleId) {
                applySpeed(now)
                lastArticleId?.takeIf { !goingBack }?.let { history.addLast(it) }
                while (history.size > HISTORY_SIZE) history.removeFirst()
                goingBack = false
                lastArticleId = now
            }
            currentArticleId()?.let(::loadLinkedChapters)
            // Time so far belongs to the previous episode.
            logListening()
            listeningId = if (session?.player?.isPlaying == true) currentArticleId() else null
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) learnDuration()
            if (playbackState != Player.STATE_ENDED) return
            val id = currentArticleId() ?: return
            val downloads = container.downloads
            val timer = container.sleepTimer
            val stopHere = timer.mode.value == SleepTimer.Mode.EndOfEpisode
            if (stopHere) timer.cancel()
            write {
                // Before setPlayed takes the finished episode out of the queue, and with it its place.
                val next = repo.nextInQueue(id)
                repo.setPlayed(id, true)
                repo.logListening(id, 0, 0, finished = true)
                downloads.onPlayed(id)
                if (stopHere || next == null) return@write
                withContext(Dispatchers.Main) { playFromQueue(next) }
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            val speed = playbackParameters.speed
            // A podcast with its own speed keeps the change for itself.
            val owner = speedOwner
            if (owner != null) {
                write { repo.feedDao.setPlaybackSpeed(owner, speed) }
            } else if (speed != container.settings.current.playbackSpeed) {
                container.settings.update { it.copy(playbackSpeed = speed) }
            }
        }
    }

    /** Podcasting 2.0: the feed links a JSON file with the chapters; loaded once, when played. */
    private fun loadLinkedChapters(articleId: Long) {
        val http = container.http
        // Not in line with the other writes: it waits for the network.
        writes.launch {
            val article = repo.articleDao.byId(articleId) ?: return@launch
            val url = article.chaptersUrl ?: return@launch
            if (article.chapters != null) return@launch
            val chapters = runCatching {
                http.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { response ->
                    if (!response.isSuccessful) return@use emptyList()
                    Chapters.parseJson(response.body?.string().orEmpty())
                }
            }.getOrDefault(emptyList())
            if (chapters.isNotEmpty()) repo.articleDao.setChaptersIfMissing(articleId, Chapters.encode(chapters))
        }
    }

    /** ID3 chapter frames (CHAP) in an MP3 file, as the player found them. */
    private fun id3Chapters(tracks: Tracks): List<Chapter> {
        val found = mutableListOf<Chapter>()
        for (group in tracks.groups) {
            for (i in 0 until group.length) {
                val metadata = group.getTrackFormat(i).metadata ?: continue
                for (j in 0 until metadata.length()) {
                    val frame = metadata.get(j) as? ChapterFrame ?: continue
                    val title = (0 until frame.subFrameCount).map { frame.getSubFrame(it) }
                        .filterIsInstance<TextInformationFrame>().firstOrNull { it.id == "TIT2" }?.values?.firstOrNull()
                    found += Chapter(frame.startTimeMs.toLong(), title.orEmpty())
                }
            }
        }
        return Chapters.clean(found)
    }

    /** Many feeds do not state the length; the player knows it once the file is open. */
    private fun learnDuration() {
        val player = session?.player ?: return
        val id = currentArticleId() ?: return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        write { repo.articleDao.learnDuration(id, duration / 1000) }
    }

    private fun endBufferMs(): Long = container.settings.current.endBufferSeconds * 1000L

    /**
     * While playing: once only the end buffer is left, jump to the end. Reaching the end does the
     * rest as usual (played, download deleted, next in the queue).
     */
    private suspend fun watchEndBuffer() {
        while (true) {
            val player = session?.player ?: return
            val buffer = endBufferMs()
            if (buffer > 0 && player.duration != C.TIME_UNSET &&
                Episodes.inEndBuffer(player.currentPosition, player.duration, buffer)
            ) {
                player.seekTo(player.duration)
                return
            }
            delay(END_BUFFER_CHECK_MS)
        }
    }

    /** Writes the listening time since the last call to the statistics. */
    private fun logListening() {
        val id = listeningId ?: return
        val player = session?.player ?: return
        val now = SystemClock.elapsedRealtime()
        val listened = now - listeningSince
        listeningSince = now
        if (listened <= 0) return
        val content = (listened * player.playbackParameters.speed).toLong()
        write { repo.logListening(id, listened, content) }
    }

    private fun currentArticleId(): Long? = session?.player?.currentMediaItem?.mediaId?.toLongOrNull()

    /** Stores the position of the current episode. A finished episode is handled by [Player.STATE_ENDED]. */
    private fun savePosition() {
        val player = session?.player ?: return
        val id = currentArticleId() ?: return
        if (player.playbackState == Player.STATE_ENDED) return
        val position = player.currentPosition
        write { repo.savePlayPosition(id, position) }
    }

    /** A missing or forbidden file does not come back by asking again; network trouble may pass. */
    private class NoRetryOnClientError : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val e = info.exception
            if (e is HttpDataSource.InvalidResponseCodeException && e.responseCode in 400..499) return C.TIME_UNSET
            return super.getRetryDelayMsFor(info)
        }
    }

    companion object {
        private const val LAST_EPISODE = "lastEpisode"
        const val SEEK_BACK_MS = 10_000L
        const val SEEK_FORWARD_MS = 30_000L
        /** While playing, the position is stored this often, so little is lost if the app is killed. */
        private const val SAVE_INTERVAL_MS = 10_000L
        private const val END_BUFFER_CHECK_MS = 500L
        /** "Previous" within this time of an episode's start goes to the episode before. */
        const val RESTART_WINDOW_MS = 5_000L
        private const val HISTORY_SIZE = 20
        private val TRUSTED_BROWSERS = setOf(
            "com.google.android.projection.gearhead",
            "com.google.android.carassistant",
            "com.google.android.googlequicksearchbox",
        )
        private val WIDGET_EVENTS = intArrayOf(
            Player.EVENT_IS_PLAYING_CHANGED,
            Player.EVENT_PLAY_WHEN_READY_CHANGED,
            Player.EVENT_PLAYBACK_STATE_CHANGED,
            Player.EVENT_MEDIA_ITEM_TRANSITION,
            Player.EVENT_MEDIA_METADATA_CHANGED,
            Player.EVENT_POSITION_DISCONTINUITY,
            Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            Player.EVENT_TIMELINE_CHANGED,
        )
    }
}
