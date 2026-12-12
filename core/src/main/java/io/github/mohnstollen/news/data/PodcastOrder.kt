package io.github.mohnstollen.news.data

/** How the podcast grid is sorted and filtered. */
object PodcastOrder {
    enum class Sort(val label: String) {
        TITLE("Alphabetisch"),
        LATEST("Neueste Folge"),
        UNHEARD("Ungehörte Folgen"),
    }

    /** Filter choices in days; 0 shows all. */
    val FILTER_DAYS = listOf(0, 7, 30)

    fun filterLabel(days: Int) = when (days) {
        0 -> "Alle"
        7 -> "Neu in 7 Tagen"
        30 -> "Neu in 30 Tagen"
        else -> "Neu in $days Tagen"
    }

    fun sortOf(name: String): Sort = Sort.entries.firstOrNull { it.name == name } ?: Sort.TITLE

    /**
     * [entries] in the chosen order, only those with an episode from the last [days] days (all
     * for 0). Ties, and podcasts without episodes, go by title.
     */
    fun apply(entries: List<PodcastEntry>, sort: Sort, days: Int, now: Long): List<PodcastEntry> {
        val since = if (days > 0) now - days * DAY_MS else null
        val shown = if (since == null) entries else entries.filter { (it.latest ?: 0L) >= since }
        val byTitle = compareBy<PodcastEntry> { it.feed.title.lowercase() }
        return when (sort) {
            Sort.TITLE -> shown.sortedWith(byTitle)
            Sort.LATEST -> shown.sortedWith(compareByDescending<PodcastEntry> { it.latest ?: 0L }.then(byTitle))
            Sort.UNHEARD -> shown.sortedWith(compareByDescending<PodcastEntry> { it.unread }.then(byTitle))
        }
    }

    /**
     * The podcasts whose title or folder contains every word of [query], ignoring case and accents
     * ("lohr" finds "Löhr"). A blank query keeps all.
     */
    fun search(entries: List<PodcastEntry>, query: String): List<PodcastEntry> {
        val words = fold(query).split(separators).filter { it.isNotEmpty() }
        if (words.isEmpty()) return entries
        return entries.filter { entry ->
            val text = fold(entry.feed.title + " " + entry.feed.category.orEmpty())
            words.all { it in text }
        }
    }

    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private val marks = Regex("\\p{M}+")

    private fun fold(text: String): String =
        java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD).replace(marks, "")

    private const val DAY_MS = 24L * 60 * 60 * 1000
}
