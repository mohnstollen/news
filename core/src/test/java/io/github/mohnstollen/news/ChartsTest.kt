package io.github.mohnstollen.news

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.mohnstollen.news.data.ChartList
import io.github.mohnstollen.news.data.Charts
import io.github.mohnstollen.news.data.Recommender
import io.github.mohnstollen.news.ui.container
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.robolectric.annotation.Config
import java.io.IOException

/** The charts, against stand-ins for Apple and ARD Sounds that answer as the real ones do. */
@Config(application = PodfangTestApp::class, sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ChartsUiTest : UiTestBase() {
    private fun teaser(id: String, title: String) =
        """{"teaserType":"showTeaser","assetId":"$id","title":"$title","rubricTitle":"Krimi",
            "target":{"url":"/sendung/x/$id/"},"tracking":{"piano":{"teaser_publisher":"NDR"}},
            "squareImage":{"templateURL":"https://img.example.org/a?w={width}"}}"""

    private var ardPage = """<html><script id="env-config" type="application/json">{}</script>
        <script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"initialData":{"widgets":[
        {"title":null,"teasers":[]},
        {"title":"Podcast Charts","teasers":[${teaser("urn:ard:show:1", "Machtmotive!")},${teaser("urn:ard:episode:9", "Nur eine Folge")}]},
        {"title":"Neu dabei","teasers":[${teaser("urn:ard:show:2", "Nur in Sounds")},${teaser("urn:ard:show:3", "Altbekannt")}]}
        ]}}}}</script></html>"""

    private fun apple(title: String, author: String, feed: String) =
        """{"collectionName":"$title","artistName":"$author","feedUrl":"$feed","genreIds":["26"]}"""

    private fun setUp(server: MockWebServer) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val body = when (url.encodedPath) {
                    "/api/v2/de/podcasts/top/50/podcasts.json" ->
                        """{"feed":{"results":[{"artistName":"Paul","id":"17","name":"Beispielfeed",
                            "genres":[{"name":"Nachrichten"}],"url":"https://podcasts.example/17"}]}}"""
                    "/lookup" -> """{"results":[${apple("Beispielfeed", "Paul", "https://example.org/17.xml")}]}"""
                    "/search" -> when (url.queryParameter("term")) {
                        "Machtmotive!" -> """{"results":[${apple("Machtmotive", "Irgendwer", "https://example.org/x.xml")},
                            ${apple("Machtmotive", "ARD", "https://example.org/macht.xml")},
                            ${apple("Machtmotive heute", "ARD", "https://example.org/y.xml")}]}"""
                        else -> """{"results":[${apple("Etwas anderes", "ARD", "https://example.org/z.xml")}]}"""
                    }
                    "/ard/" -> ardPage
                    "/graphql" -> if ("show:3" in request.body.readUtf8()) {
                        """{"data":{"show":{"feedUrl":"https://example.org/alt.xml"}}}"""
                    } else """{"data":{"show":{"feedUrl":"crid://ndr.de/1"}}}"""
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setBody(body)
            }
        }
        server.start()
        val http = context.container.http
        context.container.charts = Charts(
            http, Recommender(http, repo, server.url("/"), "DE"),
            appleUrl = server.url("/"), ardUrl = server.url("/ard/"), ardApiUrl = server.url("/graphql"), country = "DE",
        )
    }

    private fun shows(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test(timeout = 120000)
    fun chartsAndNewPodcastsAreListedAndTheirFeedsFound() {
        val server = MockWebServer()
        setUp(server)
        val charts = context.container.charts
        runBlocking {
            val top = charts.load(ChartList.APPLE).single()
            assertEquals("Nachrichten", top.genre)
            assertEquals("https://example.org/17.xml", charts.resolve(top)!!.feedUrl)

            val ard = charts.load(ChartList.ARD_CHARTS).single()
            assertEquals("NDR", ard.author)
            assertEquals("https://img.example.org/a?w=200", ard.artworkUrl)
            assertEquals("the broadcaster's among equal titles", "https://example.org/macht.xml", charts.resolve(ard)!!.feedUrl)

            val (only, old) = charts.load(ChartList.ARD_NEW)
            assertNull("a similar title is not the podcast", charts.resolve(only))
            assertEquals("the feed the ARD names", "https://example.org/alt.xml", charts.resolve(old)!!.feedUrl)
        }

        compose.onNodeWithContentDescription("Mehr", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Podcasts entdecken").performClick()
        shows("Charts und Neues")
        compose.onNodeWithText("Charts").performClick()
        shows("Paul · Nachrichten")
        compose.onNodeWithContentDescription("Abonniert").assertIsDisplayed()
        compose.onNodeWithText("Neu bei ARD Sounds").performClick()
        shows("Nur in Sounds")
        val view = compose.activity.window.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bitmap)) }
        java.io.File("build/screenshots").mkdirs()
        java.io.FileOutputStream("build/screenshots/podfang-entdecken.png").use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        compose.onNodeWithText("Nur in Sounds").performClick()
        shows("In ARD Sounds ansehen")

        // The page looks different one day: said, not shown as an empty list.
        ardPage = "<html></html>"
        assertThrows(IOException::class.java) { runBlocking { charts.load(ChartList.ARD_NEW) } }
        server.shutdown()
    }
}
