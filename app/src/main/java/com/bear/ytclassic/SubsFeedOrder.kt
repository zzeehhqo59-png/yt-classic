package com.bear.ytclassic

/**
 * Pure rules for the การติดตาม feed (6.3.7). Order top to bottom: live-now cards (more current viewers
 * first), then the เกี่ยวข้องที่สุด row, then the newest uploads. With no live stream the row is first.
 */
object SubsFeedOrder {
    enum class Section { LIVE, RELEVANT, LATEST }
    val ORDER = listOf(Section.LIVE, Section.RELEVANT, Section.LATEST)

    /** Sections actually shown, in [ORDER]. */
    fun sections(liveCount: Int, rowShown: Boolean, latestCount: Int): List<Section> = ORDER.filter {
        when (it) {
            Section.LIVE -> liveCount > 0
            Section.RELEVANT -> rowShown
            Section.LATEST -> latestCount > 0
        }
    }

    /** Live now first (more viewers first; unknown viewers last among lives), then newest upload first. */
    fun sort(items: List<VideoItem>): List<VideoItem> {
        val (live, rest) = items.partition { it.live }
        return live.sortedByDescending { it.views } + rest.sortedByDescending { it.uploadedMs }
    }

    /** Viewer line for a live card, only when the page really gave a count. */
    fun viewersLabel(v: VideoItem): String? = if (v.live && v.views > 0) "ดูอยู่ ${Fmt.shortNum(v.views)} คน" else null

    fun rowShown(enabled: Boolean, rowItems: Int): Boolean = enabled && rowItems > 0
}
