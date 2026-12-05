package com.bear.ytclassic

/**
 * Pure Shorts helpers: share URLs, list interleave, quality pick, like after a double-tap.
 * No Android types so unit tests can run on the JVM.
 */
object ShortsLogic {
    const val EMPTY_MESSAGE = "ยังไม่มี Shorts\nติดตามช่องที่มี Shorts หรือค้นหาคลิป Shorts แล้วเปิดจากผลการค้นหา"
    const val ERROR_MESSAGE = "โหลด Shorts ไม่สำเร็จ"
    const val RETRY_MESSAGE = "โหลด Shorts ไม่สำเร็จ\nตรวจสอบอินเทอร์เน็ตแล้วกดลองอีกครั้ง"
    /** Load more while fewer than this many clips wait after the current one (≥4 from the end). */
    const val LOAD_MORE_WHEN_LEFT = ShortsAhead.TARGET_AHEAD
    const val SEARCH_ATTEMPTS = 5
    const val PLAYER_ERROR = "เล่นคลิปนี้ไม่ได้"
    /** Shorts players are released after Shorts has been out of view this long. */
    const val IDLE_RELEASE_MS = 60_000L
    /** Comments sheets kept in memory (fetched only when opened). */
    const val COMMENTS_KEEP = 4

    /** Access-ordered map that drops the least recently used entry above [max]. */
    fun <K, V> lru(max: Int): MutableMap<K, V> = object : LinkedHashMap<K, V>(max + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
    }

    /** Error pill text: a failed info load wins over a player error; none while (re)loading. */
    fun uiError(loadingNow: Boolean, loadError: String?, playerError: Boolean): String? =
        if (loadingNow) null else loadError ?: if (playerError) PLAYER_ERROR else null

    /** Prewarm the saved first clip only when the discover feed is about to load (not for an opened clip). */
    fun shouldWarm(sessionPending: Boolean, loadStarted: Boolean, showingSession: Boolean): Boolean =
        !sessionPending && (!loadStarted || showingSession)

    private val idInPath = Regex("(?:youtu\\.be/|youtube\\.com/(?:shorts/|embed/|live/|v/|watch\\?.*v=))([A-Za-z0-9_-]{11})")
    private val idInQuery = Regex("[?&]v=([A-Za-z0-9_-]{11})")

    fun videoId(url: String): String? =
        idInPath.find(url)?.groupValues?.get(1) ?: idInQuery.find(url)?.groupValues?.get(1)

    /** Stable clip key: the 11-char video id when the URL has one, else the URL itself. */
    fun clipId(url: String): String = videoId(url) ?: url

    /** Share URL required by the Shorts page: youtube.com/shorts/<id>. */
    fun shareUrl(url: String): String {
        val id = videoId(url) ?: return url
        return "https://www.youtube.com/shorts/$id"
    }

    /** Double-tap always likes; it never unlikes (the heart button still toggles). */
    fun afterDoubleTapLike(current: Int): Int = Likes.LIKE

    fun startIndex(items: List<VideoItem>, url: String?, requested: Int): Int {
        if (items.isEmpty()) return 0
        val byUrl = url?.let { u -> items.indexOfFirst { it.url == u } }?.takeIf { it >= 0 }
        return (byUrl ?: requested).coerceIn(0, items.lastIndex)
    }

    fun shouldLoadMore(index: Int, size: Int, hasMore: Boolean): Boolean =
        size > 0 && ShortsAhead.keepLoading(index, size, hasMore)

    /** Round-robin across per-channel pages, dropping non-shorts and duplicate URLs. */
    fun interleave(lists: List<List<VideoItem>>): List<VideoItem> {
        val seen = HashSet<String>()
        val out = ArrayList<VideoItem>()
        val queues = lists.map { list -> ArrayDeque(list.filter { it.kind == 0 && it.isShortClip() }) }
        var added = true
        while (added) {
            added = false
            for (q in queues) {
                while (q.isNotEmpty()) {
                    val v = q.removeFirst()
                    if (seen.add(v.url)) {
                        out.add(v)
                        added = true
                        break
                    }
                }
            }
        }
        return out
    }

    fun dedupe(items: List<VideoItem>): List<VideoItem> {
        val seen = HashSet<String>()
        return items.filter { it.kind == 0 && it.isShortClip() && it.url.isNotEmpty() && seen.add(clipId(it.url)) }
    }

    /**
     * Pick a quality index the same way the main player does: preferred height, else Auto,
     * else the highest at or below 720.
     */
    fun pickQualityIndex(heights: List<Int>, want: Int, autoHeight: Int = Int.MAX_VALUE): Int {
        if (heights.isEmpty()) return 0
        if (want > 0) {
            heights.indexOfLast { it in 1..want }.takeIf { it >= 0 }?.let { return it }
            heights.indexOfFirst { it in 1 until autoHeight }.takeIf { it >= 0 }?.let { return it }
        }
        heights.indexOfFirst { it == autoHeight || it == 0 }.takeIf { it >= 0 }?.let { return it }
        return heights.indexOfLast { it in 1..720 }.takeIf { it >= 0 } ?: 0
    }

    /** After a retry failed again: move on only when a next clip is already in the list. */
    fun skipAfterRetryFail(index: Int, size: Int): Boolean = index >= 0 && index + 1 < size

    /** The player may show (poster hidden) only for the current page's own clip, after its first frame, without error. */
    fun showVideo(current: Boolean, firstFrame: Boolean, error: String?, playingUrl: String?, itemUrl: String?): Boolean =
        current && firstFrame && error == null && playingUrl != null && playingUrl == itemUrl

    /** บันทึกปัญหา detail for a failed clip: video id + reason. */
    fun failDetail(url: String?, reason: String?): String =
        "คลิป ${clipId(url.orEmpty()).ifEmpty { url.orEmpty() }} · ${reason.orEmpty().ifBlank { "ไม่ทราบสาเหตุ" }}"
}
