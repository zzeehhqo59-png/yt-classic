package com.bear.ytclassic

import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException

/**
 * Clips that keep failing (6.3.6b): an unavailable clip (private / removed / blocked) is dropped at
 * once, any other error after [MAX_ERRORS] failures. Dropped = removed from the saved start batch
 * ([ShortsSaved]) and marked seen for good ([ShortsSeen.markBad]) so it never comes back.
 */
object ShortsErrors {
    const val MAX_ERRORS = 2
    private val counts = ShortsLogic.lru<String, Int>(64)

    fun shouldDrop(count: Int, unavailable: Boolean): Boolean = unavailable || count >= MAX_ERRORS

    fun isUnavailable(e: Throwable?): Boolean {
        var c = e
        while (c != null) {
            if (c is ContentNotAvailableException) return true
            c = c.cause
        }
        return false
    }

    /** Count one failure of [url]; returns true when the clip was dropped. */
    fun note(url: String?, e: Throwable?): Boolean {
        val id = ShortsLogic.clipId(url ?: return false)
        if (id.isEmpty()) return false
        val n = synchronized(counts) { ((counts[id] ?: 0) + 1).also { counts[id] = it } }
        if (!shouldDrop(n, isUnavailable(e))) return false
        runCatching { ShortsSeen.markBad(url); ShortsSaved.drop(url) }
        return true
    }
}
