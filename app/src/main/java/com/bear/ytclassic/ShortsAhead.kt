package com.bear.ytclassic

/**
 * Anti-starvation rules for the Shorts pager: keep clips buffered ahead,
 * load early, a "กำลังหาคลิปถัดไป" page at the end, and anti-streak that never
 * holds back the only clip left to swipe to.
 */
object ShortsAhead {
    /** Keep loading until this many clips wait after the current one. */
    const val TARGET_AHEAD = 5
    /** Empty loads in a row before the feed is rebuilt (only while the end page is showing). */
    const val MAX_MISSES = 3
    const val FOOTER_TEXT = "กำลังหาคลิปถัดไป"
    private const val HELD_CAP = 16

    fun ahead(index: Int, size: Int): Int = (size - 1 - index).coerceAtLeast(0)

    fun keepLoading(index: Int, size: Int, hasMore: Boolean): Boolean = hasMore && ahead(index, size) < TARGET_AHEAD

    /** The end page is always there once clips are shown, so a swipe always goes somewhere. */
    fun showFooter(size: Int): Boolean = size > 0

    fun onFooter(index: Int, size: Int): Boolean = size > 0 && index >= size

    /** Anti-streak inside a page, but a non-empty input never becomes empty. */
    fun spread(items: List<VideoItem>): List<VideoItem> {
        val out = ShortsSpread.spread(items)
        return if (out.isEmpty() && items.isNotEmpty()) listOf(items.first()) else out
    }

    data class Arranged(val add: List<VideoItem>, val held: List<VideoItem>)

    /**
     * Clips to insert between [before] and [after] keys. Same-channel clips are held for later
     * (not lost); when nothing is left ahead ([ahead] == 0) one clip is always added.
     */
    fun arrange(more: List<VideoItem>, held: List<VideoItem>, before: String?, after: String?, ahead: Int): Arranged {
        val all = ShortsLogic.dedupe(held + more).filter { it.url.isNotEmpty() }
        var add = ShortsSpread.spread(all, before = before, after = after)
        if (add.isEmpty() && all.isNotEmpty() && ahead <= 0) add = listOf(all.first())
        val used = add.map { it.url }.toSet()
        return Arranged(add, all.filter { it.url !in used }.take(HELD_CAP))
    }
}
