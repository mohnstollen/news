package io.github.mohnstollen.news.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/** The lists on offer under "Podcasts entdecken". */
enum class ChartList(val label: String) {
    APPLE("Charts"),
    ARD_CHARTS("ARD-Charts"),
    ARD_NEW("Neu bei ARD Sounds"),
}

/** A podcast in one of the lists. Its feed is not known yet, see [Charts.resolve]. */
data class ChartEntry(
    val list: ChartList,
    /** Apple's or the ARD's id of the podcast. */
    val id: String,
    val title: String,
    /** The makers, or the broadcaster. */
    val author: String,
    val genre: String?,
    val artworkUrl: String?,
    /** The podcast's page, for those without a feed. */
    val pageUrl: String?,
)

/**
 * Apple's podcast charts, and the charts and new podcasts of ARD Sounds, the latter as its home
 * page shows them (there is no official interface). Neither list names the podcasts' feeds; they
 * are looked up one by one when wanted, as Apple refuses many requests in a row.
 */
class Charts(
    private val http: OkHttpClient,
    private val recommender: Recommender,
    private val appleUrl: HttpUrl = "https://rss.marketingtools.apple.com/".toHttpUrl(),
    private val ardUrl: HttpUrl = "https://www.ardsounds.de/".toHttpUrl(),
    private val ardApiUrl: HttpUrl = "https://api.ardaudiothek.de/graphql".toHttpUrl(),
    private val country: String = Locale.getDefault().country.ifBlank { "DE" },
) {
    suspend fun load(list: ChartList): List<ChartEntry> = withContext(Dispatchers.IO) {
        try {
            if (list == ChartList.APPLE) apple() else ard(list)
        } catch (e: JSONException) {
            throw IOException("Unerwartete Antwort", e)
        }
    }

    private fun apple(): List<ChartEntry> {
        val url = appleUrl.newBuilder()
            .addPathSegments("api/v2/${country.lowercase(Locale.ROOT)}/podcasts/top/$APPLE_LIMIT/podcasts.json").build()
        return JSONObject(get(url)).getJSONObject("feed").getJSONArray("results").objects().map { o ->
            ChartEntry(
                list = ChartList.APPLE,
                id = o.getString("id"),
                title = o.getString("name"),
                author = o.text("artistName").orEmpty(),
                genre = o.optJSONArray("genres")?.objects()?.firstOrNull()?.text("name"),
                artworkUrl = o.text("artworkUrl100")?.replace("100x100bb", "200x200bb"),
                pageUrl = o.text("url"),
            )
        }
    }

    private fun ard(list: ChartList): List<ChartEntry> {
        val data = NEXT_DATA.find(get(ardUrl))?.groupValues?.get(1) ?: throw IOException(ARD_CHANGED)
        val widgets = JSONObject(data).optJSONObject("props")?.optJSONObject("pageProps")
            ?.optJSONObject("initialData")?.optJSONArray("widgets")?.objects() ?: throw IOException(ARD_CHANGED)
        val widget = widgets.firstOrNull {
            val title = it.text("title").orEmpty()
            when (list) {
                ChartList.ARD_NEW -> title.startsWith("Neu dabei", ignoreCase = true)
                else -> title.contains("Charts", ignoreCase = true)
            }
        } ?: throw IOException(ARD_CHANGED)
        return widget.optJSONArray("teasers")?.objects().orEmpty().mapNotNull { o ->
            val id = o.text("assetId")?.takeIf { it.startsWith("urn:ard:show:") } ?: return@mapNotNull null
            ChartEntry(
                list = list,
                id = id,
                title = o.text("title") ?: return@mapNotNull null,
                author = o.optJSONObject("tracking")?.optJSONObject("piano")?.text("teaser_publisher") ?: "ARD",
                genre = o.text("rubricTitle"),
                artworkUrl = o.optJSONObject("squareImage")?.text("templateURL")?.replace("{width}", "200"),
                pageUrl = o.optJSONObject("target")?.text("url")?.let { ardUrl.resolve(it)?.toString() },
            )
        }.distinctBy { it.id }
    }

    /** The podcast with its feed; null if it has none, as some appear in ARD Sounds only. */
    suspend fun resolve(entry: ChartEntry): CatalogPodcast? = withContext(Dispatchers.IO) {
        if (entry.list == ChartList.APPLE) return@withContext recommender.lookup(entry.id)
        // The ARD names a feed for older podcasts only, and not always a current one. Apple's
        // catalogue knows most; there only the very same title counts.
        var failure: IOException? = null
        val found = try {
            recommender.search(entry.title).filter { sameTitle(it.title, entry.title) }
                // Others may use the same title: rather the one that looks like a broadcaster's.
                .maxByOrNull { if (BROADCASTER.containsMatchIn(it.author + " " + it.feedUrl)) 1 else 0 }
        } catch (e: IOException) {
            failure = e
            null
        }
        found ?: ardFeed(entry.id)?.let {
            CatalogPodcast(entry.title, entry.author, it, entry.artworkUrl, entry.genre, genreId = null)
        } ?: failure?.let { throw it }
    }

    private fun ardFeed(id: String): String? {
        val query = JSONObject().put("query", "query(\$id: ID!) { show(id: \$id) { feedUrl } }")
            .put("variables", JSONObject().put("id", id)).toString()
        val request = Request.Builder().url(ardApiUrl).post(query.toRequestBody("application/json".toMediaType())).build()
        val show = try {
            JSONObject(call(request)).optJSONObject("data")?.optJSONObject("show")
        } catch (e: JSONException) {
            null
        }
        // Often an internal id ("crid://…") instead of an address.
        return show?.text("feedUrl")?.takeIf { it.startsWith("http") }
    }

    private fun get(url: HttpUrl) = call(Request.Builder().url(url).header("User-Agent", USER_AGENT).build())

    private fun call(request: Request): String = http.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IOException("${request.url.host} antwortet mit HTTP ${response.code}")
        response.body?.string().orEmpty()
    }

    companion object {
        private const val APPLE_LIMIT = 50
        private const val ARD_CHANGED = "ARD Sounds zeigt diese Liste nicht mehr wie bisher"
        private val NEXT_DATA = Regex("<script id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL)
        private val BROADCASTER = Regex(
            "\\b(ard|ndr|wdr|swr|mdr|rbb|br|hr|sr|funk|radiobremen|bremenzwei|deutschlandfunk|deutschlandfunkkultur|" +
                "inforadio|radioeins|sr-mediathek|zdf)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

        /** Equal but for punctuation, spaces and case. */
        fun sameTitle(a: String, b: String): Boolean = plain(a) == plain(b)

        private fun plain(title: String) = title.lowercase().replace(NOT_WORD, "")

        private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)

        /** Null instead of "" or, as org.json has it, "null". */
        private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).ifBlank { null }
    }
}
