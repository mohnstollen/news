package io.github.mohnstollen.news.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

@Serializable
data class SyncState(
    val version: Int = 1,
    val feeds: List<SyncFeed> = emptyList(),
    val articles: List<SyncArticle> = emptyList(),
    /** The queue of episodes; null in files from versions that did not sync it. */
    val queue: SyncQueue? = null,
)

/** The queue as a whole: the one changed last wins. */
@Serializable
data class SyncQueue(
    /** When it last changed; 0 if never since queue syncing came (then it is merged, not replaced). */
    val updatedAt: Long = 0,
    val episodes: List<SyncEpisode> = emptyList(),
)

/** One queued episode, with enough to store it on a device that has not fetched it yet. */
@Serializable
data class SyncEpisode(
    val feedUrl: String,
    val guid: String,
    val title: String = "",
    val link: String? = null,
    val pubDate: Long = 0,
    val enclosureUrl: String? = null,
    val enclosureType: String? = null,
    val durationSeconds: Long? = null,
    val imageUrl: String? = null,
) {
    val key: Pair<String, String> get() = feedUrl to guid
}

@Serializable
data class SyncFeed(
    val url: String,
    val title: String = "",
    val siteUrl: String? = null,
    val category: String? = null,
    val fetchFullText: Boolean = false,
    val updatedAt: Long = 0,
    /** A tombstone: the feed was unsubscribed at [updatedAt]. */
    val deleted: Boolean = false,
)

/** Star and note of one article. Only articles the user starred or annotated are synced. */
@Serializable
data class SyncArticle(
    val feedUrl: String,
    val guid: String,
    val title: String = "",
    val link: String? = null,
    val pubDate: Long = 0,
    val starred: Boolean = false,
    val note: String? = null,
    val updatedAt: Long = 0,
)

/** One device's listening, in its own file; the statistics add up the files of all devices. */
@Serializable
data class SyncStats(
    val version: Int = 1,
    val device: String = "",
    val entries: List<SyncListening> = emptyList(),
)

@Serializable
data class SyncListening(
    /** Local date of that device as days since 1970-01-01. */
    val day: Long,
    val feedUrl: String,
    val feedTitle: String = "",
    /** The episode's guid; for episodes unknown elsewhere a key of the device's own. */
    val episode: String,
    val listenedMs: Long = 0,
    val contentMs: Long = 0,
    val finished: Int = 0,
)

object SyncMerge {
    private const val INACTIVE_KEEP_MS = 180L * 24 * 60 * 60 * 1000

    /** Per feed and per article the most recent change wins; on a tie the local side wins. */
    fun merge(local: SyncState, remote: SyncState, now: Long): SyncState {
        val feeds = (local.feeds + remote.feeds)
            .groupBy { it.url }
            .map { (_, versions) -> versions.maxBy { it.updatedAt } }
        val liveUrls = feeds.filter { !it.deleted }.map { it.url }.toSet()
        val articles = (local.articles + remote.articles)
            .groupBy { it.feedUrl to it.guid }
            .map { (_, versions) -> versions.maxBy { it.updatedAt } }
            .filter { it.feedUrl in liveUrls }
            // Un-starred entries are kept for a while so the removal reaches the other devices.
            .filter { it.starred || !it.note.isNullOrBlank() || now - it.updatedAt < INACTIVE_KEEP_MS }
        return SyncState(
            feeds = feeds.sortedBy { it.url },
            articles = articles.sortedBy { it.updatedAt },
            queue = mergeQueue(local.queue, remote.queue, now)?.let { q ->
                q.copy(episodes = q.episodes.filter { it.feedUrl in liveUrls })
            },
        )
    }

    /**
     * The queue changed last wins; on a tie the local one. A side that never changed its queue
     * since queue syncing came (0) loses nothing: both are joined, the other side's order first.
     */
    fun mergeQueue(local: SyncQueue?, remote: SyncQueue?, now: Long): SyncQueue? {
        if (local == null || remote == null) return local ?: remote
        if (local.updatedAt != 0L && remote.updatedAt != 0L) {
            return if (remote.updatedAt > local.updatedAt) remote else local
        }
        val (first, second) = if (remote.updatedAt > local.updatedAt) remote to local else local to remote
        val keys = first.episodes.map { it.key }.toSet()
        val extra = second.episodes.filter { it.key !in keys }
        // Something added: a change of its own, so the other devices take it over.
        return if (extra.isEmpty()) first else SyncQueue(now, first.episodes + extra)
    }
}

class SyncException(message: String, cause: Throwable? = null) : Exception(message, cause)

class WebDavClient(private val client: OkHttpClient, user: String, password: String) {
    private companion object {
        const val PROPFIND_BODY = "<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop></d:propfind>"
        val HREF = Regex("<(?:[A-Za-z0-9_-]+:)?href>([^<]*)</(?:[A-Za-z0-9_-]+:)?href>")
    }

    private val auth = Credentials.basic(user, password, Charsets.UTF_8)

    private fun request(url: HttpUrl) = Request.Builder().url(url)
        .header("Authorization", auth)
        .header("User-Agent", USER_AGENT)

    private fun fail(code: Int): Nothing = throw SyncException(
        when (code) {
            401, 403 -> "Anmeldung abgelehnt. Bitte Benutzername und App-Passwort prüfen."
            404 -> "WebDAV-Adresse nicht gefunden. Bitte Server-Adresse und Benutzername prüfen."
            507 -> "Kein Speicherplatz mehr auf dem Server."
            else -> "Server antwortet mit HTTP $code"
        },
    )

    /** Returns null if the file does not exist. */
    fun get(url: HttpUrl): String? =
        client.newCall(request(url).get().build()).execute().use { response ->
            when {
                response.code == 404 -> null
                response.isSuccessful -> response.body?.string()
                else -> fail(response.code)
            }
        }

    fun put(url: HttpUrl, content: String, contentType: String) {
        val body = content.toByteArray().toRequestBody(contentType.toMediaType())
        client.newCall(request(url).put(body).build()).execute().use { response ->
            if (!response.isSuccessful) fail(response.code)
        }
    }

    /**
     * Asks Nextcloud for the account's user id, which can differ from the login name (e.g. when
     * logging in with an e-mail address). Returns the id; the login name if the server has no such
     * endpoint (not a Nextcloud); null if the answer says nothing either way.
     */
    fun ocsUserId(url: HttpUrl, login: String): String? {
        val request = request(url)
            .header("OCS-APIRequest", "true")
            .header("Accept", "application/json")
            .get().build()
        client.newCall(request).execute().use { response ->
            if (response.code == 404) return login
            if (!response.isSuccessful) return null
            val body = response.body?.string() ?: return null
            return try {
                Json.parseToJsonElement(body).jsonObject["ocs"]?.jsonObject?.get("data")?.jsonObject
                    ?.get("id")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            } catch (e: Exception) {
                null
            }
        }
    }

    /** Names of the files and folders in the collection; empty if it does not exist. */
    fun list(url: HttpUrl): List<String> {
        val body = PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType())
        val request = request(url).header("Depth", "1").method("PROPFIND", body).build()
        val xml = client.newCall(request).execute().use { response ->
            when {
                response.code == 404 -> return emptyList()
                response.isSuccessful -> response.body?.string().orEmpty()
                else -> fail(response.code)
            }
        }
        val own = url.encodedPath.trimEnd('/')
        return HREF.findAll(xml).mapNotNull { match ->
            val href = match.groupValues[1].trim().replace("&amp;", "&")
            val path = (href.toHttpUrlOrNull()?.encodedPath ?: href).trimEnd('/')
            if (path == own || path.isEmpty()) null
            else java.net.URLDecoder.decode(path.substringAfterLast('/').replace("+", "%2B"), "UTF-8")
        }.toList()
    }

    /** Creates the collection; an existing one is not an error. */
    fun mkcol(url: HttpUrl) {
        client.newCall(request(url).method("MKCOL", null).build()).execute().use { response ->
            // 405: already exists
            if (!response.isSuccessful && response.code != 405) fail(response.code)
        }
    }
}

object DavUrls {
    /**
     * The user's WebDAV root. A plain server address ("cloud.example.com") is expanded to the
     * Nextcloud files endpoint; an address that already points into WebDAV is used unchanged.
     */
    fun root(server: String, user: String): HttpUrl {
        val base = normalizeUrl(server.trim().trimEnd('/')).toHttpUrlOrNull()
            ?: throw SyncException("Ungültige Server-Adresse")
        if (pointsIntoDav(base)) return base
        return base.newBuilder().addPathSegments("remote.php/dav/files").addPathSegment(user).build()
    }

    private fun pointsIntoDav(url: HttpUrl) = url.encodedPath.let { it.contains("/remote.php/") || it.contains("/dav") }

    /** Where Nextcloud tells the user id; null if the address already points into WebDAV. */
    fun ocsUser(server: String): HttpUrl? {
        val base = normalizeUrl(server.trim().trimEnd('/')).toHttpUrlOrNull()
            ?: throw SyncException("Ungültige Server-Adresse")
        if (pointsIntoDav(base)) return null
        return base.newBuilder().addPathSegments("ocs/v2.php/cloud/user").addQueryParameter("format", "json").build()
    }

    fun segments(folder: String): List<String> = folder.split('/').map { it.trim() }.filter { it.isNotEmpty() }

    fun child(parent: HttpUrl, name: String): HttpUrl = parent.newBuilder().addPathSegment(name).build()
}

class SyncManager(
    private val client: OkHttpClient,
    private val settings: SettingsStore,
    private val repository: Repository,
    /** Podfang only: subscriptions and listening positions with gPodder Sync, too. */
    private val gpodder: GpodderSync? = null,
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    /** Two-way sync. Returns the number of feeds that were added locally. Throws [SyncException]. */
    suspend fun sync(): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val prefs = settings.current
            if (!prefs.syncConfigured) throw SyncException("Nextcloud ist nicht eingerichtet")
            try {
                val login = prefs.ncUser.trim()
                val dav = WebDavClient(client, login, settings.ncPassword)
                var folder = DavUrls.root(prefs.ncServer, davUser(dav, prefs, login))
                for (segment in DavUrls.segments(prefs.ncFolder)) {
                    folder = DavUrls.child(folder, segment)
                    dav.mkcol(folder)
                }
                val stateUrl = DavUrls.child(folder, STATE_FILE)

                val remote = dav.get(stateUrl)?.takeIf { it.isNotBlank() }?.let {
                    try {
                        json.decodeFromString<SyncState>(it)
                    } catch (e: Exception) {
                        throw SyncException("Die Datei $STATE_FILE auf dem Server ist beschädigt", e)
                    }
                } ?: SyncState()

                val local = repository.exportSyncState()
                val merged = SyncMerge.merge(local, remote, System.currentTimeMillis())
                val added = repository.applySyncState(merged, queueExportedAt = local.queue?.updatedAt)
                dav.put(stateUrl, json.encodeToString(SyncState.serializer(), merged), "application/json")
                // A plain OPML copy, so the subscriptions are usable with other apps too.
                dav.put(DavUrls.child(folder, OPML_FILE), repository.exportOpml(), "text/x-opml")
                statsRound(dav, DavUrls.child(folder, STATS_DIR))
                val fromGpodder = gpodderRound(prefs, login)

                settings.update { it.copy(lastSync = System.currentTimeMillis(), lastSyncError = null) }
                added + fromGpodder
            } catch (e: Exception) {
                val message = when (e) {
                    is SyncException -> e.message!!
                    is IOException -> "Server nicht erreichbar: ${e.message ?: e.javaClass.simpleName}"
                    else -> throw e
                }
                settings.update { it.copy(lastSyncError = message) }
                throw SyncException(message, e)
            }
        }
    }

    /**
     * The gPodder Sync part, if wanted. Its trouble (above all: the app missing on the server) is
     * noted on its own and does not fail the rest of the sync.
     */
    private suspend fun gpodderRound(prefs: Prefs, login: String): Int {
        val sync = gpodder ?: return 0
        if (!prefs.gpodderSync) return 0
        return try {
            val api = GpodderClient(client, prefs.ncServer, login, settings.ncPassword)
            sync.sync(api, "$login@${prefs.ncServer.trim()}").also { settings.update { it.copy(gpodderStatus = null) } }
        } catch (e: Exception) {
            val message = when (e) {
                is GpodderMissingException, is SyncException -> e.message!!
                is IOException -> "gPodder Sync nicht erreichbar: ${e.message ?: e.javaClass.simpleName}"
                is kotlinx.serialization.SerializationException -> "gPodder Sync: unerwartete Antwort des Servers"
                else -> throw e
            }
            settings.update { it.copy(gpodderStatus = message) }
            0
        }
    }

    /**
     * The statistics: each device writes its own listening to a file of its own in [dir] (so
     * nothing can clash) and reads those of the others, which the statistics add up.
     */
    private suspend fun statsRound(dav: WebDavClient, dir: HttpUrl) {
        dav.mkcol(dir)
        val device = repository.deviceId()
        val ownName = "$device.json"
        val names = dav.list(dir).filter { it.endsWith(".json") }
        val own = json.encodeToString(SyncStats.serializer(), repository.exportStats(device))
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(own.toByteArray())
            .take(8).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xff) }
        if (ownName !in names || repository.statsChanged(hash)) {
            dav.put(DavUrls.child(dir, ownName), own, "application/json")
            repository.markStatsUploaded(hash)
        }
        val others = mutableListOf<SyncStats>()
        val unreadable = mutableListOf<String>()
        for (name in names - ownName) {
            val id = name.removeSuffix(".json")
            val stats = try {
                dav.get(DavUrls.child(dir, name))?.let { json.decodeFromString<SyncStats>(it) }
            } catch (e: IllegalArgumentException) {
                // Also a SerializationException: a damaged file. What was known of the device stays.
                null
            }
            if (stats == null) unreadable += id else others += stats.copy(device = id)
        }
        repository.applyRemoteStats(others, unreadable)
    }

    /** The user id for the WebDAV path; looked up once per login and server, then remembered. */
    private fun davUser(dav: WebDavClient, prefs: Prefs, login: String): String {
        val key = "$login@${prefs.ncServer.trim()}"
        if (prefs.ncDavUserFor == key && prefs.ncDavUser.isNotBlank()) return prefs.ncDavUser
        val url = DavUrls.ocsUser(prefs.ncServer) ?: return login
        val id = try {
            dav.ocsUserId(url, login)
        } catch (e: IOException) {
            null
        } ?: return login
        settings.update { it.copy(ncDavUser = id, ncDavUserFor = key) }
        return id
    }

    private companion object {
        const val STATE_FILE = "news-sync.json"
        const val OPML_FILE = "feeds.opml"
        /** One statistics file per device. */
        const val STATS_DIR = "Statistik"
    }
}
