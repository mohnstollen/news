package io.github.mohnstollen.news

import io.github.mohnstollen.news.data.Feed
import io.github.mohnstollen.news.data.PodcastEntry
import io.github.mohnstollen.news.data.PodcastOrder
import io.github.mohnstollen.news.data.PodcastOrder.Sort
import org.junit.Assert.assertEquals
import org.junit.Test

class PodcastOrderTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1000 * day

    private fun entry(title: String, unread: Int, latestDaysAgo: Long?) =
        PodcastEntry(Feed(url = "https://$title.example", title = title), unread, latestDaysAgo?.let { now - it * day })

    private val entries = listOf(
        entry("bier und Bahn", unread = 3, latestDaysAgo = 40),
        entry("Alles Geschichte", unread = 0, latestDaysAgo = 2),
        entry("Crashkurs", unread = 12, latestDaysAgo = 10),
        entry("Club Room", unread = 3, latestDaysAgo = null),
    )

    private fun titles(sort: Sort, days: Int = 0) = PodcastOrder.apply(entries, sort, days, now).map { it.feed.title }

    @Test
    fun sortsByTitleNewestEpisodeOrUnheard() {
        assertEquals(listOf("Alles Geschichte", "bier und Bahn", "Club Room", "Crashkurs"), titles(Sort.TITLE))
        assertEquals(listOf("Alles Geschichte", "Crashkurs", "bier und Bahn", "Club Room"), titles(Sort.LATEST))
        assertEquals("ties by title", listOf("Crashkurs", "bier und Bahn", "Club Room", "Alles Geschichte"), titles(Sort.UNHEARD))
    }

    @Test
    fun filtersByTheNewestEpisode() {
        assertEquals(listOf("Alles Geschichte"), titles(Sort.TITLE, days = 7))
        assertEquals(listOf("Alles Geschichte", "Crashkurs"), titles(Sort.TITLE, days = 30))
        assertEquals(4, titles(Sort.TITLE, days = 0).size)
        assertEquals("unknown sort falls back", Sort.TITLE, PodcastOrder.sortOf("kaputt"))
    }

    @Test
    fun searchesTitlesAndFoldersIgnoringCaseAndAccents() {
        val podcasts = entries + PodcastEntry(
            Feed(url = "https://faz.example", title = "F.A.Z. Löhr & Pennekamp", category = "Politik"), 1, now,
        )
        fun found(query: String) = PodcastOrder.search(podcasts, query).map { it.feed.title }
        assertEquals(listOf("bier und Bahn"), found("BIER"))
        assertEquals("accents", listOf("F.A.Z. Löhr & Pennekamp"), found("lohr"))
        assertEquals("every word, in any order", listOf("F.A.Z. Löhr & Pennekamp"), found("pennekamp löhr"))
        assertEquals("folder", listOf("F.A.Z. Löhr & Pennekamp"), found("politik"))
        assertEquals("part of a word, spaces around", listOf("Crashkurs", "Club Room"), found("  c r "))
        assertEquals(emptyList<String>(), found("bier geschichte"))
        assertEquals("blank keeps all", 5, found(" ").size)
    }
}
