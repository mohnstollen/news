package io.github.mohnstollen.news.data

/** The order in which the queue is played. */
object PlayOrder {
    /**
     * What follows the episode [currentId] in [queue]: those after it, then, once the end is
     * reached, those before it. Without a current episode, or if it is not queued, the queue from
     * the top.
     */
    fun <T> upNext(queue: List<T>, currentId: Long?, id: (T) -> Long): List<T> {
        val index = queue.indexOfFirst { id(it) == currentId }
        return if (index < 0) queue else queue.drop(index + 1) + queue.take(index)
    }
}
