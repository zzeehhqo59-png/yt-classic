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
    const val DONE_TEXT = "ดูคลิปจากช่องที่ติดตามครบแล้ว"
    const val RELOAD_TEXT = "โหลดใหม่"
    const val NO_SUBS_TEXT = "ยังไม่ได้ติดตามช่องใด\nติดตามช่องก่อน แล้ว Shorts จากช่องที่ติดตามจะขึ้นที่นี่"

    /** What the end page shows. */
    enum class End { LOADING, DONE, NO_SUBS }

    fun endMode(hasSubs: Boolean?, exhausted: Boolean): End = when {
        hasSubs == false -> End.NO_SUBS
        exhausted -> End.DONE
        else -> End.LOADING
    }

    /** Poster behind the player / retry pill: the clip's own thumbnail, else YouTube's by video id. */
    fun posterUrl(v: VideoItem): String? =
        v.thumb?.takeIf { it.isNotBlank() } ?: ShortsLogic.clipId(v.url).takeIf { it.isNotEmpty() }?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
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
     * (not lost) while other clips can go in; when only one channel is left they are added anyway
     * (never starve).
     */
    fun arrange(more: List<VideoItem>, held: List<VideoItem>, before: String?, after: String?, ahead: Int): Arranged {
        val all = ShortsLogic.dedupe(held + more).filter { it.url.isNotEmpty() }
        var add = ShortsSpread.spread(all, before = before, after = after)
        if (add.isEmpty() && all.isNotEmpty()) add = ShortsSpread.spread(all, dropHeld = false)
        val used = add.map { it.url }.toSet()
        return Arranged(add, all.filter { it.url !in used }.take(HELD_CAP))
    }
}
