package io.github.mohnstollen.news.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.DatabaseView
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "feeds", indices = [Index(value = ["url"], unique = true)])
data class Feed(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val siteUrl: String? = null,
    val category: String? = null,
    /** Download the full article text for new entries during a refresh. */
    val fetchFullText: Boolean = false,
    val lastFetched: Long = 0,
    val lastError: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    /** Last time the user changed this subscription; used to resolve sync conflicts. */
    val updatedAt: Long = 0,
    /** Include this feed's new articles in the "new articles" notification. */
    @ColumnInfo(defaultValue = "1") val notify: Boolean = true,
    /** Cover art from the feed (podcast artwork); null if the feed has none. */
    val imageUrl: String? = null,
    /** Download new episodes of this feed after each update. */
    @ColumnInfo(defaultValue = "0") val autoDownload: Boolean = false,
    /** Playback speed for this podcast's episodes; null: the app's speed. */
    val playbackSpeed: Float? = null,
    /** Seconds skipped at the start of an episode not begun yet (an intro); 0: none. */
    @ColumnInfo(defaultValue = "0") val skipIntroSeconds: Int = 0,
    /** Left out of automatic updates, e.g. a podcast of no interest for now or one that stopped. */
    @ColumnInfo(defaultValue = "0") val updatesPaused: Boolean = false,
)

@Entity(
    tableName = "articles",
    foreignKeys = [
        ForeignKey(
            entity = Feed::class,
            parentColumns = ["id"],
            childColumns = ["feedId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["feedId", "guid"], unique = true), Index("pubDate")],
)
data class Article(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val feedId: Long,
    val guid: String,
    val title: String,
    val link: String? = null,
    val author: String? = null,
    /** Plain-text teaser shown in the list. */
    val summary: String = "",
    /** HTML as delivered by the feed. */
    val content: String? = null,
    /** HTML extracted from the linked web page. */
    val fullText: String? = null,
    val pubDate: Long,
    val fetchedAt: Long,
    val read: Boolean = false,
    /** When it was marked read; 0 while unread. Read articles drop out of the lists after a while. */
    @ColumnInfo(defaultValue = "0") val readAt: Long = 0,
    val starred: Boolean = false,
    val note: String? = null,
    /** Last time star or note changed; 0 if never. Used for sync. */
    val stateUpdatedAt: Long = 0,
    /** Attached audio or video file (podcast episode); null for plain articles. */
    val enclosureUrl: String? = null,
    val enclosureType: String? = null,
    /** File size in bytes as stated by the feed; null if unknown. */
    val enclosureLength: Long? = null,
    /** Playing time in seconds as stated by the feed; null if unknown. */
    val durationSeconds: Long? = null,
    /** Artwork of the episode; null to fall back to the feed's image. */
    val imageUrl: String? = null,
    /** Where playback stopped, in milliseconds; 0 if never started or played to the end. */
    @ColumnInfo(defaultValue = "0") val playPosition: Long = 0,
    /** When the episode was played to the end; 0 if not. */
    @ColumnInfo(defaultValue = "0") val playedAt: Long = 0,
    /** Downloaded file in app storage; null if not downloaded. */
    val downloadPath: String? = null,
    /** When it was archived (left out of the lists); 0 if not archived. */
    @ColumnInfo(defaultValue = "0") val archivedAt: Long = 0,
    /** Chapters as JSON, see [Chapters]; null while none are known. */
    val chapters: String? = null,
    /** Podcasting 2.0 chapters file, loaded when the episode is played. */
    val chaptersUrl: String? = null,
)

/** Full-text index over the searchable columns of [Article]; Room keeps it in sync. */
@Fts4(contentEntity = Article::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "articles_fts")
data class ArticleFts(
    val title: String,
    val summary: String,
    val content: String?,
    val fullText: String?,
    val note: String?,
)

/** Episodes waiting to be played, in the order of [position]. The current episode is not in it. */
@Entity(
    tableName = "queue",
    foreignKeys = [
        ForeignKey(entity = Article::class, parentColumns = ["id"], childColumns = ["articleId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class QueueEntry(
    @PrimaryKey val articleId: Long,
    val position: Long,
)

/**
 * Where an episode was heard, not yet sent to gPodder Sync: one row per episode, the latest
 * change. [startedMs] is where that listening began.
 */
@Entity(
    tableName = "play_actions",
    foreignKeys = [
        ForeignKey(entity = Article::class, parentColumns = ["id"], childColumns = ["articleId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class PlayAction(
    @PrimaryKey val articleId: Long,
    val startedMs: Long,
    val positionMs: Long,
    /** When it happened, ms since 1970. */
    val at: Long,
)

/** Small values about syncing, e.g. when the queue last changed here ([QUEUE_CHANGED]). */
@Entity(tableName = "sync_meta")
data class SyncMeta(
    @PrimaryKey val name: String,
    val value: Long,
)

@Dao
interface SyncMetaDao {
    @Query("SELECT value FROM sync_meta WHERE name = :name")
    suspend fun get(name: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(meta: SyncMeta)

    companion object {
        /** When the queue last changed on this device (or was taken over from the sync), ms since 1970. */
        const val QUEUE_CHANGED = "queueChangedAt"

        /** This device's random id, which names its statistics file. */
        const val DEVICE_ID = "deviceId"

        /** Hash of the statistics file last uploaded, so an unchanged one is not sent again. */
        const val STATS_UPLOADED = "statsUploadedHash"
    }
}

/** A [PlayAction] with what gPodder Sync needs to know the episode. */
data class PlayActionRow(
    val articleId: Long,
    val startedMs: Long,
    val positionMs: Long,
    val at: Long,
    val feedUrl: String,
    val guid: String,
    val enclosureUrl: String?,
    val durationSeconds: Long?,
)

@Dao
interface PlayActionDao {
    @Query("INSERT OR IGNORE INTO play_actions (articleId, startedMs, positionMs, at) VALUES (:articleId, :positionMs, :positionMs, :at)")
    suspend fun insertIfNew(articleId: Long, positionMs: Long, at: Long)

    @Query("UPDATE play_actions SET positionMs = :positionMs, at = :at WHERE articleId = :articleId")
    suspend fun update(articleId: Long, positionMs: Long, at: Long)

    /** Records a change; where the listening began stays as it was. (No UPSERT: Android 8 lacks it.) */
    @Transaction
    suspend fun record(articleId: Long, positionMs: Long, at: Long) {
        insertIfNew(articleId, positionMs, at)
        update(articleId, positionMs, at)
    }

    @Query(
        "SELECT p.articleId, p.startedMs, p.positionMs, p.at, f.url AS feedUrl, a.guid, a.enclosureUrl, a.durationSeconds " +
            "FROM play_actions p JOIN articles a ON a.id = p.articleId JOIN feeds f ON f.id = a.feedId",
    )
    suspend fun pending(): List<PlayActionRow>

    @Query("SELECT * FROM play_actions WHERE articleId = :articleId")
    suspend fun byArticle(articleId: Long): PlayAction?

    /** Sent: gone, unless it changed meanwhile. */
    @Query("DELETE FROM play_actions WHERE articleId = :articleId AND at = :at")
    suspend fun sent(articleId: Long, at: Long)

    @Query("DELETE FROM play_actions")
    suspend fun clear()
}

data class QueueItem(
    val id: Long,
    val title: String,
    val feedTitle: String,
    val durationSeconds: Long?,
    val playPosition: Long,
    val downloaded: Boolean,
    val imageUrl: String? = null,
    val feedImageUrl: String? = null,
)

/**
 * Listening time per day and episode, for the statistics. Keeps the feed's address and title, so
 * the numbers survive when the episode or the feed is deleted.
 */
@Entity(tableName = "listen_log", primaryKeys = ["day", "articleId"])
data class ListenEntry(
    /** Local date as days since 1970-01-01. */
    val day: Long,
    val articleId: Long,
    val feedUrl: String,
    val feedTitle: String,
    /** Time actually spent listening. */
    val listenedMs: Long,
    /** Playing time of the episode that was covered; more than [listenedMs] at higher speeds. */
    val contentMs: Long,
    /** How often the episode was played to the end on that day. */
    val finished: Int = 0,
    /** The episode's guid, so other devices can tell the same episode; null for old entries of deleted episodes. */
    val guid: String? = null,
)

/** Listening time of another device of the same account, from its statistics file on the Nextcloud. */
@Entity(tableName = "remote_listen_log", primaryKeys = ["device", "day", "episode"])
data class RemoteListenEntry(
    val device: String,
    val day: Long,
    /** Tells the episode within its feed: its guid, or a key of that device's own for unknown ones. */
    val episode: String,
    val feedUrl: String,
    val feedTitle: String,
    val listenedMs: Long,
    val contentMs: Long,
    val finished: Int,
)

/** The listening of this device and of the others, added up by the statistics. */
@DatabaseView(
    viewName = "listening",
    value = "SELECT day, feedUrl, feedTitle, listenedMs, contentMs, finished, " +
        "feedUrl || ' ' || COALESCE(guid, 'id:' || articleId) AS episode FROM listen_log " +
        "UNION ALL SELECT day, feedUrl, feedTitle, listenedMs, contentMs, finished, " +
        "feedUrl || ' ' || episode AS episode FROM remote_listen_log",
)
data class Listening(
    val day: Long,
    val feedUrl: String,
    val feedTitle: String,
    val listenedMs: Long,
    val contentMs: Long,
    val finished: Int,
    val episode: String,
)

data class ListenTotals(
    val listenedMs: Long,
    val contentMs: Long,
    val finished: Int,
    val episodes: Int,
)

data class FeedListening(
    val feedUrl: String,
    val feedTitle: String,
    val listenedMs: Long,
    val episodes: Int,
)

/** An episode listened to on one day, for the history. */
data class HistoryItem(
    /** Local date as days since 1970-01-01. */
    val day: Long,
    val id: Long,
    val title: String,
    val feedTitle: String,
    val durationSeconds: Long?,
    val playPosition: Long,
    val playedAt: Long,
    val imageUrl: String?,
    val feedImageUrl: String?,
    /** Time spent listening to it that day. */
    val listenedMs: Long,
)

data class DayListening(val day: Long, val listenedMs: Long)

@Dao
interface QueueDao {
    @Query(
        "SELECT a.id, a.title, f.title AS feedTitle, a.durationSeconds, a.playPosition, " +
            "(a.downloadPath IS NOT NULL) AS downloaded, a.imageUrl, f.imageUrl AS feedImageUrl " +
            "FROM queue q JOIN articles a ON a.id = q.articleId JOIN feeds f ON f.id = a.feedId ORDER BY q.position",
    )
    fun observe(): Flow<List<QueueItem>>

    @Query("SELECT articleId FROM queue ORDER BY position")
    fun observeIds(): Flow<List<Long>>

    @Query("SELECT articleId FROM queue ORDER BY position")
    suspend fun ids(): List<Long>

    @Query("SELECT MIN(position) FROM queue")
    suspend fun minPosition(): Long?

    @Query("SELECT MAX(position) FROM queue")
    suspend fun maxPosition(): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: QueueEntry)

    @Query("DELETE FROM queue WHERE articleId = :articleId")
    suspend fun remove(articleId: Long)

    @Query("DELETE FROM queue")
    suspend fun clear()

    @Query("UPDATE queue SET position = :position WHERE articleId = :articleId")
    suspend fun setPosition(articleId: Long, position: Long)

    /** The queue in its order, with what another device needs to find or store each episode. */
    @Query(
        "SELECT f.url AS feedUrl, a.guid, a.title, a.link, a.pubDate, a.enclosureUrl, a.enclosureType, " +
            "a.durationSeconds, a.imageUrl FROM queue q JOIN articles a ON a.id = q.articleId " +
            "JOIN feeds f ON f.id = a.feedId ORDER BY q.position",
    )
    suspend fun syncRows(): List<QueueSyncRow>
}

data class QueueSyncRow(
    val feedUrl: String,
    val guid: String,
    val title: String,
    val link: String?,
    val pubDate: Long,
    val enclosureUrl: String?,
    val enclosureType: String?,
    val durationSeconds: Long?,
    val imageUrl: String?,
)

@Dao
interface ListenDao {
    @Query(
        "UPDATE listen_log SET listenedMs = listenedMs + :listenedMs, contentMs = contentMs + :contentMs, " +
            "finished = finished + :finished, feedTitle = :feedTitle WHERE day = :day AND articleId = :articleId",
    )
    suspend fun add(day: Long, articleId: Long, feedTitle: String, listenedMs: Long, contentMs: Long, finished: Int): Int

    @Insert
    suspend fun insert(entry: ListenEntry)

    /** All devices of the account, added up ([Listening]). */
    @Query(
        "SELECT COALESCE(SUM(listenedMs), 0) AS listenedMs, COALESCE(SUM(contentMs), 0) AS contentMs, " +
            "COALESCE(SUM(finished), 0) AS finished, COUNT(DISTINCT episode) AS episodes " +
            "FROM listening WHERE day >= :fromDay",
    )
    fun observeTotals(fromDay: Long): Flow<ListenTotals>

    /** Feeds by listening time on all devices; the title is the one last seen. */
    @Query(
        "SELECT feedUrl, (SELECT l2.feedTitle FROM listening l2 WHERE l2.feedUrl = l.feedUrl ORDER BY l2.day DESC LIMIT 1) " +
            "AS feedTitle, SUM(listenedMs) AS listenedMs, COUNT(DISTINCT episode) AS episodes " +
            "FROM listening l WHERE day >= :fromDay GROUP BY feedUrl ORDER BY listenedMs DESC LIMIT :limit",
    )
    fun observeTopFeeds(fromDay: Long, limit: Int): Flow<List<FeedListening>>

    @Query("SELECT day, SUM(listenedMs) AS listenedMs FROM listening WHERE day >= :fromDay GROUP BY day ORDER BY day")
    fun observeDays(fromDay: Long): Flow<List<DayListening>>

    /**
     * What was listened to on all devices, per day and episode, the latest day first; within a day
     * the unfinished ones first, then by when they were finished. Without episodes deleted since.
     */
    @Query(
        "SELECT l.day, a.id, a.title, f.title AS feedTitle, a.durationSeconds, a.playPosition, a.playedAt, " +
            "a.imageUrl, f.imageUrl AS feedImageUrl, SUM(l.listenedMs) AS listenedMs " +
            "FROM listening l JOIN feeds f ON f.url = l.feedUrl " +
            "JOIN articles a ON a.feedId = f.id AND a.guid = substr(l.episode, length(l.feedUrl) + 2) " +
            "GROUP BY l.day, a.id ORDER BY l.day DESC, (a.playedAt = 0) DESC, a.playedAt DESC, a.id DESC LIMIT :limit",
    )
    fun observeHistory(limit: Int): Flow<List<HistoryItem>>

    @Query("SELECT DISTINCT feedUrl FROM listening")
    suspend fun feedUrls(): List<String>

    /** This device's own listening, for its statistics file. */
    @Query("SELECT * FROM listen_log ORDER BY day, articleId")
    suspend fun own(): List<ListenEntry>

    @Query("DELETE FROM remote_listen_log WHERE device = :device")
    suspend fun clearDevice(device: String)

    @Query("DELETE FROM remote_listen_log WHERE device NOT IN (:keep)")
    suspend fun keepOnlyDevices(keep: List<String>)

    @Query("DELETE FROM remote_listen_log")
    suspend fun clearRemote()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRemote(entries: List<RemoteListenEntry>)
}

/** Remembers unsubscribed feeds so a sync does not bring them back. */
@Entity(tableName = "deleted_feeds")
data class DeletedFeed(
    @PrimaryKey val url: String,
    val deletedAt: Long,
)

data class FeedWithUnread(
    @Embedded val feed: Feed,
    val unread: Int,
)

/** A podcast for the grid: open episodes, and when its newest episode came out (null: none yet). */
data class PodcastEntry(
    @Embedded val feed: Feed,
    val unread: Int,
    val latest: Long?,
)

data class ArticleListItem(
    val id: Long,
    val feedId: Long,
    val feedTitle: String,
    val title: String,
    val summary: String,
    val pubDate: Long,
    val read: Boolean,
    val starred: Boolean,
    val hasNote: Boolean,
    /** Folder of the article's feed. */
    val category: String? = null,
    /** When it was marked read; 0 if unread or read before this was recorded. */
    val readAt: Long = 0,
    /** A podcast episode: the entry has an audio or video file. */
    val hasAudio: Boolean = false,
    val durationSeconds: Long? = null,
    val playPosition: Long = 0,
    val playedAt: Long = 0,
    val downloaded: Boolean = false,
    val archived: Boolean = false,
    /** Artwork of the episode, else of its podcast. */
    val imageUrl: String? = null,
    val feedImageUrl: String? = null,
)

data class DownloadRow(val id: Long, val downloadPath: String)

data class DownloadedEpisode(
    val id: Long,
    val title: String,
    val feedTitle: String,
    val durationSeconds: Long?,
    val playPosition: Long,
    val downloadPath: String,
    val pubDate: Long,
)

/** Which articles [ArticleDao.observeList] returns, by archive state. */
const val NOT_ARCHIVED = 0
const val ARCHIVED = 1
const val ANY = 2

data class ArticleSyncRow(
    val feedUrl: String,
    val guid: String,
    val title: String,
    val link: String?,
    val pubDate: Long,
    val starred: Boolean,
    val note: String?,
    val stateUpdatedAt: Long,
)

@Dao
interface FeedDao {
    @Query(
        "SELECT f.*, (SELECT COUNT(*) FROM articles a WHERE a.feedId = f.id AND a.read = 0) AS unread " +
            "FROM feeds f ORDER BY f.title COLLATE NOCASE",
    )
    fun observeWithUnread(): Flow<List<FeedWithUnread>>

    @Query(
        "SELECT f.*, (SELECT COUNT(*) FROM articles a WHERE a.feedId = f.id AND a.read = 0) AS unread, " +
            "(SELECT MAX(a.pubDate) FROM articles a WHERE a.feedId = f.id) AS latest " +
            "FROM feeds f ORDER BY f.title COLLATE NOCASE",
    )
    fun observePodcasts(): Flow<List<PodcastEntry>>

    @Query("UPDATE feeds SET updatesPaused = :paused WHERE id = :id")
    suspend fun setUpdatesPaused(id: Long, paused: Boolean)

    @Query("SELECT * FROM feeds ORDER BY title COLLATE NOCASE")
    suspend fun all(): List<Feed>

    @Query("SELECT * FROM feeds WHERE id = :id")
    suspend fun byId(id: Long): Feed?

    @Query("SELECT * FROM feeds WHERE id = :id")
    fun observeById(id: Long): Flow<Feed?>

    @Query("SELECT * FROM feeds WHERE url = :url")
    suspend fun byUrl(url: String): Feed?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(feed: Feed): Long

    @Query(
        "UPDATE feeds SET title = :title, url = :url, category = :category, fetchFullText = :fetchFullText, " +
            "updatedAt = :updatedAt WHERE id = :id",
    )
    suspend fun updateSubscription(
        id: Long,
        title: String,
        url: String,
        category: String?,
        fetchFullText: Boolean,
        updatedAt: Long,
    )

    @Query("UPDATE feeds SET notify = :notify WHERE id = :id")
    suspend fun setNotify(id: Long, notify: Boolean)

    @Query("UPDATE feeds SET autoDownload = :autoDownload WHERE id = :id")
    suspend fun setAutoDownload(id: Long, autoDownload: Boolean)

    @Query("UPDATE feeds SET playbackSpeed = :speed, skipIntroSeconds = :skipIntroSeconds WHERE id = :id")
    suspend fun setPlaybackOptions(id: Long, speed: Float?, skipIntroSeconds: Int)

    @Query("UPDATE feeds SET playbackSpeed = :speed WHERE id = :id")
    suspend fun setPlaybackSpeed(id: Long, speed: Float)

    @Query("UPDATE feeds SET etag = NULL, lastModified = NULL WHERE id = :id")
    suspend fun clearCacheHeaders(id: Long)

    @Query(
        "UPDATE feeds SET lastFetched = :now, lastError = NULL, etag = :etag, lastModified = :lastModified, " +
            "siteUrl = COALESCE(:siteUrl, siteUrl), imageUrl = COALESCE(:imageUrl, imageUrl) WHERE id = :id",
    )
    suspend fun fetchSucceeded(
        id: Long,
        now: Long,
        etag: String?,
        lastModified: String?,
        siteUrl: String?,
        imageUrl: String? = null,
    )

    /** Podcasts that came in through sync carry their address as title until the feed is loaded. */
    @Query("UPDATE feeds SET title = :title WHERE id = :id AND (title = url OR title = '')")
    suspend fun fillPlaceholderTitle(id: Long, title: String)

    @Query("UPDATE feeds SET lastFetched = :now, lastError = :error WHERE id = :id")
    suspend fun fetchFailed(id: Long, now: Long, error: String)

    /** When the feeds were last loaded successfully or not; null without feeds. */
    @Query("SELECT MAX(lastFetched) FROM feeds")
    suspend fun lastFetched(): Long?

    @Query("DELETE FROM feeds WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTombstone(tombstone: DeletedFeed)

    @Query("DELETE FROM deleted_feeds WHERE url = :url")
    suspend fun removeTombstone(url: String)

    @Query("SELECT * FROM deleted_feeds")
    suspend fun tombstones(): List<DeletedFeed>
}

@Dao
interface ArticleDao {
    @Query(
        "SELECT a.id, a.feedId, f.title AS feedTitle, a.title, a.summary, a.pubDate, a.read, a.starred, " +
            "(a.note IS NOT NULL AND a.note != '') AS hasNote, f.category AS category, a.readAt, " +
            "(a.enclosureUrl IS NOT NULL) AS hasAudio, a.durationSeconds, a.playPosition, a.playedAt, " +
            "(a.downloadPath IS NOT NULL) AS downloaded, (a.archivedAt > 0) AS archived, " +
            "a.imageUrl, f.imageUrl AS feedImageUrl " +
            "FROM articles a JOIN feeds f ON f.id = a.feedId " +
            "WHERE (:feedId IS NULL OR a.feedId = :feedId) AND (:starredOnly = 0 OR a.starred = 1) " +
            // archive: NOT_ARCHIVED (0), ARCHIVED (1) or ANY (2)
            "AND (:archive = 2 OR (:archive = 1) = (a.archivedAt > 0)) " +
            "ORDER BY a.pubDate DESC, a.id DESC LIMIT 5000",
    )
    fun observeList(feedId: Long?, starredOnly: Boolean, archive: Int = NOT_ARCHIVED): Flow<List<ArticleListItem>>

    /** [match] is an FTS expression, see [SearchQuery]. Read articles are included. */
    @Query(
        "SELECT a.id, a.feedId, f.title AS feedTitle, a.title, a.summary, a.pubDate, a.read, a.starred, " +
            "(a.note IS NOT NULL AND a.note != '') AS hasNote, f.category AS category, a.readAt, " +
            "(a.enclosureUrl IS NOT NULL) AS hasAudio, a.durationSeconds, a.playPosition, a.playedAt, " +
            "(a.downloadPath IS NOT NULL) AS downloaded, (a.archivedAt > 0) AS archived, " +
            "a.imageUrl, f.imageUrl AS feedImageUrl " +
            "FROM articles a JOIN feeds f ON f.id = a.feedId JOIN articles_fts ON articles_fts.docid = a.id " +
            "WHERE articles_fts MATCH :match " +
            "AND (:feedId IS NULL OR a.feedId = :feedId) AND (:starredOnly = 0 OR a.starred = 1) " +
            "ORDER BY a.pubDate DESC, a.id DESC LIMIT 1000",
    )
    fun observeSearch(match: String, feedId: Long?, starredOnly: Boolean): Flow<List<ArticleListItem>>

    @Query(
        "SELECT a.id, a.feedId, f.title AS feedTitle, a.title, a.summary, a.pubDate, a.read, a.starred, " +
            "(a.note IS NOT NULL AND a.note != '') AS hasNote, f.category AS category, a.readAt, " +
            "(a.enclosureUrl IS NOT NULL) AS hasAudio, a.durationSeconds, a.playPosition, a.playedAt, " +
            "(a.downloadPath IS NOT NULL) AS downloaded, (a.archivedAt > 0) AS archived, " +
            "a.imageUrl, f.imageUrl AS feedImageUrl " +
            "FROM articles a JOIN feeds f ON f.id = a.feedId WHERE a.id IN (:ids) " +
            "ORDER BY a.pubDate DESC, a.id DESC",
    )
    suspend fun listItems(ids: List<Long>): List<ArticleListItem>

    @Query(
        "SELECT a.id, a.feedId, f.title AS feedTitle, a.title, a.summary, a.pubDate, a.read, a.starred, " +
            "(a.note IS NOT NULL AND a.note != '') AS hasNote, f.category AS category, a.readAt, " +
            "(a.enclosureUrl IS NOT NULL) AS hasAudio, a.durationSeconds, a.playPosition, a.playedAt, " +
            "(a.downloadPath IS NOT NULL) AS downloaded, (a.archivedAt > 0) AS archived, " +
            "a.imageUrl, f.imageUrl AS feedImageUrl " +
            "FROM articles a JOIN feeds f ON f.id = a.feedId WHERE a.read = 0 " +
            "AND (:feedId IS NULL OR a.feedId = :feedId) AND (:folder IS NULL OR f.category = :folder) " +
            "ORDER BY a.pubDate DESC, a.id DESC LIMIT :limit",
    )
    suspend fun newestUnread(limit: Int, feedId: Long? = null, folder: String? = null): List<ArticleListItem>

    @Query(
        "SELECT COUNT(*) FROM articles a JOIN feeds f ON f.id = a.feedId WHERE a.read = 0 " +
            "AND (:feedId IS NULL OR a.feedId = :feedId) AND (:folder IS NULL OR f.category = :folder)",
    )
    suspend fun countUnread(feedId: Long? = null, folder: String? = null): Int

    @Query("SELECT COUNT(*) FROM articles WHERE read = 0")
    fun observeUnreadCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM articles WHERE starred = 1")
    fun observeStarredCount(): Flow<Int>

    @Query("SELECT playPosition FROM articles WHERE id = :id")
    suspend fun playPosition(id: Long): Long?

    @Query("UPDATE articles SET archivedAt = :archivedAt WHERE id IN (:ids)")
    suspend fun setArchived(ids: List<Long>, archivedAt: Long)

    /** Unlike [setRead], keeps the time already read articles were read. */
    @Query("UPDATE articles SET read = 1, readAt = :now WHERE id IN (:ids) AND read = 0")
    suspend fun markReadIfUnread(ids: List<Long>, now: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM articles WHERE feedId = :feedId AND enclosureUrl IS NOT NULL)")
    suspend fun hasEpisodes(feedId: Long): Boolean

    /** The inbox ("Neu") for the car: episodes neither played, archived nor queued; newest first. */
    @Query(
        "SELECT a.id, a.feedId, f.title AS feedTitle, a.title, a.summary, a.pubDate, a.read, a.starred, " +
            "(a.note IS NOT NULL AND a.note != '') AS hasNote, f.category AS category, a.readAt, " +
            "(a.enclosureUrl IS NOT NULL) AS hasAudio, a.durationSeconds, a.playPosition, a.playedAt, " +
            "(a.downloadPath IS NOT NULL) AS downloaded, (a.archivedAt > 0) AS archived, " +
            "a.imageUrl, f.imageUrl AS feedImageUrl " +
            "FROM articles a JOIN feeds f ON f.id = a.feedId " +
            "WHERE a.enclosureUrl IS NOT NULL AND a.playedAt = 0 AND a.read = 0 AND a.archivedAt = 0 " +
            "AND a.id NOT IN (SELECT articleId FROM queue) ORDER BY a.pubDate DESC, a.id DESC LIMIT :limit",
    )
    suspend fun inbox(limit: Int): List<ArticleListItem>

    /** Episodes of one podcast, newest first; archived ones too, but not those without a file. */
    @Query(
        "SELECT a.id, a.feedId, f.title AS feedTitle, a.title, a.summary, a.pubDate, a.read, a.starred, " +
            "(a.note IS NOT NULL AND a.note != '') AS hasNote, f.category AS category, a.readAt, " +
            "(a.enclosureUrl IS NOT NULL) AS hasAudio, a.durationSeconds, a.playPosition, a.playedAt, " +
            "(a.downloadPath IS NOT NULL) AS downloaded, (a.archivedAt > 0) AS archived, " +
            "a.imageUrl, f.imageUrl AS feedImageUrl " +
            "FROM articles a JOIN feeds f ON f.id = a.feedId " +
            "WHERE a.feedId = :feedId AND a.enclosureUrl IS NOT NULL ORDER BY a.pubDate DESC, a.id DESC LIMIT :limit",
    )
    suspend fun episodes(feedId: Long, limit: Int): List<ArticleListItem>

    /** Episodes whose title contains [text] (ignoring case), newest first; for voice requests. */
    @Query(
        "SELECT a.id, a.feedId, f.title AS feedTitle, a.title, a.summary, a.pubDate, a.read, a.starred, " +
            "(a.note IS NOT NULL AND a.note != '') AS hasNote, f.category AS category, a.readAt, " +
            "(a.enclosureUrl IS NOT NULL) AS hasAudio, a.durationSeconds, a.playPosition, a.playedAt, " +
            "(a.downloadPath IS NOT NULL) AS downloaded, (a.archivedAt > 0) AS archived, " +
            "a.imageUrl, f.imageUrl AS feedImageUrl " +
            "FROM articles a JOIN feeds f ON f.id = a.feedId " +
            "WHERE a.enclosureUrl IS NOT NULL AND a.title LIKE '%' || :text || '%' " +
            "ORDER BY a.pubDate DESC, a.id DESC LIMIT :limit",
    )
    suspend fun episodesTitled(text: String, limit: Int): List<ArticleListItem>

    @Query("SELECT title FROM articles WHERE feedId = :feedId ORDER BY pubDate DESC LIMIT :limit")
    suspend fun recentTitles(feedId: Long, limit: Int): List<String>

    @Query("SELECT id, downloadPath FROM articles WHERE downloadPath IS NOT NULL")
    suspend fun downloads(): List<DownloadRow>

    @Query("SELECT downloadPath FROM articles WHERE feedId = :feedId AND downloadPath IS NOT NULL")
    suspend fun downloadPaths(feedId: Long): List<String>

    @Query("SELECT * FROM articles WHERE id = :id")
    fun observe(id: Long): Flow<Article?>

    @Query("SELECT * FROM articles WHERE id = :id")
    suspend fun byId(id: Long): Article?

    @Query("SELECT * FROM articles WHERE feedId = :feedId AND enclosureUrl = :url LIMIT 1")
    suspend fun byEnclosure(feedId: Long, url: String): Article?

    @Query("SELECT * FROM articles WHERE feedId = :feedId AND guid = :guid")
    suspend fun byGuid(feedId: Long, guid: String): Article?

    /** Returns the new row ids; -1 for entries that already existed. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(articles: List<Article>): List<Long>

    /** [readAt] is the current time when marking read, 0 when marking unread. */
    @Query("UPDATE articles SET read = :read, readAt = :readAt WHERE id IN (:ids)")
    suspend fun setRead(ids: List<Long>, read: Boolean, readAt: Long)

    @Query(
        "UPDATE articles SET read = 1, readAt = :now WHERE read = 0 " +
            "AND (:feedId IS NULL OR feedId = :feedId) AND (:starredOnly = 0 OR starred = 1)",
    )
    suspend fun markAllRead(feedId: Long?, starredOnly: Boolean, now: Long)

    @Query("UPDATE articles SET starred = :starred, stateUpdatedAt = :now WHERE id = :id")
    suspend fun setStarred(id: Long, starred: Boolean, now: Long)

    @Query("UPDATE articles SET note = :note, stateUpdatedAt = :now WHERE id = :id")
    suspend fun setNote(id: Long, note: String?, now: Long)

    @Query("UPDATE articles SET starred = :starred, note = :note, stateUpdatedAt = :stateUpdatedAt WHERE id = :id")
    suspend fun applySyncedState(id: Long, starred: Boolean, note: String?, stateUpdatedAt: Long)

    @Query("UPDATE articles SET fullText = :html WHERE id = :id")
    suspend fun setFullText(id: Long, html: String?)

    @Query("SELECT guid FROM articles WHERE feedId = :feedId AND content IS NULL")
    suspend fun guidsWithoutContent(feedId: Long): List<String>

    @Query(
        "UPDATE articles SET content = :content, summary = :summary " +
            "WHERE feedId = :feedId AND guid = :guid AND content IS NULL",
    )
    suspend fun backfillContent(feedId: Long, guid: String, content: String?, summary: String)

    /** Entries stored without an attached media file: from before version 4, or added through sync. */
    @Query("SELECT guid FROM articles WHERE feedId = :feedId AND enclosureUrl IS NULL")
    suspend fun guidsWithoutEnclosure(feedId: Long): List<String>

    @Query(
        "UPDATE articles SET enclosureUrl = :url, enclosureType = :type, enclosureLength = :length, " +
            "durationSeconds = :durationSeconds, imageUrl = COALESCE(imageUrl, :imageUrl) " +
            "WHERE feedId = :feedId AND guid = :guid AND enclosureUrl IS NULL",
    )
    suspend fun backfillEnclosure(
        feedId: Long,
        guid: String,
        url: String,
        type: String?,
        length: Long?,
        durationSeconds: Long?,
        imageUrl: String?,
    )


    /** The player found out the length; only fills it in where the feed did not say. */
    @Query("UPDATE articles SET durationSeconds = :seconds WHERE id = :id AND durationSeconds IS NULL")
    suspend fun learnDuration(id: Long, seconds: Long)

    @Query(
        "SELECT a.id, a.title, f.title AS feedTitle, a.durationSeconds, a.playPosition, a.downloadPath, a.pubDate " +
            "FROM articles a JOIN feeds f ON f.id = a.feedId WHERE a.downloadPath IS NOT NULL ORDER BY a.pubDate DESC",
    )
    fun observeDownloaded(): Flow<List<DownloadedEpisode>>

    /** Only where none are known yet: chapters from the feed win over those found later. */
    @Query("UPDATE articles SET chapters = :chapters WHERE id = :id AND chapters IS NULL")
    suspend fun setChaptersIfMissing(id: Long, chapters: String)

    @Query("SELECT guid FROM articles WHERE feedId = :feedId AND chapters IS NULL AND chaptersUrl IS NULL")
    suspend fun guidsWithoutChapters(feedId: Long): List<String>

    @Query(
        "UPDATE articles SET chapters = COALESCE(chapters, :chapters), chaptersUrl = COALESCE(chaptersUrl, :chaptersUrl) " +
            "WHERE feedId = :feedId AND guid = :guid",
    )
    suspend fun backfillChapters(feedId: Long, guid: String, chapters: String?, chaptersUrl: String?)

    @Query("UPDATE articles SET playPosition = :positionMs WHERE id = :id")
    suspend fun setPlayPosition(id: Long, positionMs: Long)

    /** [playedAt] is the current time when finished, 0 to mark as not played. Resets the position. */
    @Query("UPDATE articles SET playedAt = :playedAt, playPosition = 0 WHERE id = :id")
    suspend fun setPlayed(id: Long, playedAt: Long)

    @Query("UPDATE articles SET downloadPath = :path WHERE id = :id")
    suspend fun setDownloadPath(id: Long, path: String?)

    /**
     * Removes old, read entries that the feed no longer lists (so they cannot come back as unread).
     * Downloaded and queued episodes stay.
     */
    @Query(
        "DELETE FROM articles WHERE feedId = :feedId AND read = 1 AND starred = 0 " +
            "AND (note IS NULL OR note = '') AND downloadPath IS NULL " +
            "AND pubDate < :cutoff AND guid NOT IN (:keepGuids) AND id NOT IN (SELECT articleId FROM queue)",
    )
    suspend fun deleteOld(feedId: Long, cutoff: Long, keepGuids: List<String>): Int

    @Query(
        "SELECT f.url AS feedUrl, a.guid, a.title, a.link, a.pubDate, a.starred, a.note, a.stateUpdatedAt " +
            "FROM articles a JOIN feeds f ON f.id = a.feedId WHERE a.stateUpdatedAt > 0",
    )
    suspend fun syncRows(): List<ArticleSyncRow>
}

@Database(
    entities = [
        Feed::class, Article::class, DeletedFeed::class, ArticleFts::class, QueueEntry::class, ListenEntry::class,
        PlayAction::class, SyncMeta::class, RemoteListenEntry::class,
    ],
    views = [Listening::class],
    version = 12,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun feedDao(): FeedDao
    abstract fun articleDao(): ArticleDao
    abstract fun queueDao(): QueueDao
    abstract fun listenDao(): ListenDao
    abstract fun playActionDao(): PlayActionDao
    abstract fun syncMetaDao(): SyncMetaDao

    companion object {
        /** Adds the per-feed notification switch and the search index. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE feeds ADD COLUMN notify INTEGER NOT NULL DEFAULT 1")
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `articles_fts` USING FTS4(`title` TEXT NOT NULL, " +
                        "`summary` TEXT NOT NULL, `content` TEXT, `fullText` TEXT, `note` TEXT, " +
                        "tokenize=unicode61, content=`articles`)",
                )
                db.execSQL("INSERT INTO articles_fts(articles_fts) VALUES('rebuild')")
            }
        }

        /** Records when an article was read. Articles read before count as read long ago. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE articles ADD COLUMN readAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Podcast support: attached media files, artwork, playback position and downloads. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE feeds ADD COLUMN imageUrl TEXT")
                db.execSQL("ALTER TABLE articles ADD COLUMN enclosureUrl TEXT")
                db.execSQL("ALTER TABLE articles ADD COLUMN enclosureType TEXT")
                db.execSQL("ALTER TABLE articles ADD COLUMN enclosureLength INTEGER")
                db.execSQL("ALTER TABLE articles ADD COLUMN durationSeconds INTEGER")
                db.execSQL("ALTER TABLE articles ADD COLUMN imageUrl TEXT")
                db.execSQL("ALTER TABLE articles ADD COLUMN playPosition INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE articles ADD COLUMN playedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE articles ADD COLUMN downloadPath TEXT")
            }
        }

        /** Archive and automatic downloads. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE articles ADD COLUMN archivedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE feeds ADD COLUMN autoDownload INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Queue of episodes and the listening log for the statistics. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `queue` (`articleId` INTEGER NOT NULL, `position` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`articleId`), FOREIGN KEY(`articleId`) REFERENCES `articles`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `listen_log` (`day` INTEGER NOT NULL, `articleId` INTEGER NOT NULL, " +
                        "`feedUrl` TEXT NOT NULL, `feedTitle` TEXT NOT NULL, `listenedMs` INTEGER NOT NULL, " +
                        "`contentMs` INTEGER NOT NULL, `finished` INTEGER NOT NULL, PRIMARY KEY(`day`, `articleId`))",
                )
            }
        }

        /** Chapters of episodes. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE articles ADD COLUMN chapters TEXT")
                db.execSQL("ALTER TABLE articles ADD COLUMN chaptersUrl TEXT")
            }
        }

        /** Listening positions waiting for gPodder Sync. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `play_actions` (`articleId` INTEGER NOT NULL, `startedMs` INTEGER NOT NULL, " +
                        "`positionMs` INTEGER NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`articleId`), " +
                        "FOREIGN KEY(`articleId`) REFERENCES `articles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
            }
        }

        /** Speed and intro to skip per podcast. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE feeds ADD COLUMN playbackSpeed REAL")
                db.execSQL("ALTER TABLE feeds ADD COLUMN skipIntroSeconds INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Podcasts left out of automatic updates. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE feeds ADD COLUMN updatesPaused INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Small values about syncing: when the queue last changed. */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_meta` (`name` TEXT NOT NULL, `value` INTEGER NOT NULL, PRIMARY KEY(`name`))",
                )
            }
        }

        /** Statistics of all devices: the episode's guid in the log, the other devices' listening, and both together. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE listen_log ADD COLUMN guid TEXT")
                db.execSQL("UPDATE listen_log SET guid = (SELECT a.guid FROM articles a WHERE a.id = listen_log.articleId)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `remote_listen_log` (`device` TEXT NOT NULL, `day` INTEGER NOT NULL, " +
                        "`episode` TEXT NOT NULL, `feedUrl` TEXT NOT NULL, `feedTitle` TEXT NOT NULL, " +
                        "`listenedMs` INTEGER NOT NULL, `contentMs` INTEGER NOT NULL, `finished` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`device`, `day`, `episode`))",
                )
                db.execSQL(LISTENING_VIEW)
            }
        }

        val MIGRATIONS = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
            MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12,
        )

        private const val LISTENING_VIEW = "CREATE VIEW `listening` AS SELECT day, feedUrl, feedTitle, listenedMs, contentMs, finished, " +
            "feedUrl || ' ' || COALESCE(guid, 'id:' || articleId) AS episode FROM listen_log " +
            "UNION ALL SELECT day, feedUrl, feedTitle, listenedMs, contentMs, finished, " +
            "feedUrl || ' ' || episode AS episode FROM remote_listen_log"
    }
}

/** Whether a list still shows an article, given the "hide read articles" setting. */
object ReadVisibility {
    const val NEVER = -1

    /**
     * [hideAfterMinutes]: [NEVER] keeps read articles in the list, 0 drops them at once, otherwise
     * they stay for that long after being read. What was read by [clearedAt], when "mark all" was
     * used, is gone at once, unless read articles are kept for good.
     */
    fun isVisible(read: Boolean, readAt: Long, hideAfterMinutes: Int, now: Long, clearedAt: Long = 0): Boolean =
        !read || hideAfterMinutes == NEVER ||
            (hideAfterMinutes > 0 && readAt > now - hideAfterMinutes * 60_000L && readAt > clearedAt)

    /** "Neu (3 Std.)", "Neu (3 Tage)". */
    fun windowLabel(hours: Int): String = when {
        hours == 7 * 24 -> "1 Woche"
        hours == 24 -> "1 Tag"
        hours % 24 == 0 -> "${hours / 24} Tage"
        else -> "$hours Std."
    }

    /** Spans offered for the "Neu" quick filter, in hours. */
    val WINDOWS = listOf(3, 6, 12, 24, 3 * 24, 7 * 24)
}

/** Turns what the user typed into an FTS expression: every word must occur, as a word prefix. */
object SearchQuery {
    private val separators = Regex("[^\\p{L}\\p{N}]+")

    /** Returns null if the input contains nothing to search for. */
    fun toMatch(input: String): String? =
        input.lowercase().split(separators).filter { it.isNotEmpty() }
            .joinToString(" ") { "$it*" }.ifEmpty { null }
}
