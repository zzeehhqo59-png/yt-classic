package com.bear.ytclassic

/**
 * Pure rules for the Shorts discover feed (6.3.1: back to the pre-6.0.27 mix).
 * General Shorts searches ([QUERIES]) plus Shorts found in YouTube kiosks
 * (trending music / gaming / …, never the LIVE kiosk) give many different
 * channels. YouTube-marked short-form only; seen and hidden clips skipped;
 * never the same channel twice in a row.
 */
object ShortsDiscover {
    const val PAGE = 8
    /** General searches used before 6.0.27. */
    val QUERIES = listOf("#shorts", "shorts")
    /** "videos" drops Shorts on YouTube search; "all" keeps reel items (then filtered by [keep]). */
    const val SEARCH_FILTER = "all"
    /** LIVE kiosk items are streams, not Shorts. */
    const val LIVE_KIOSK = "live"
    /** Later pages: wait at most this long for any source. */
    const val FILL_TIMEOUT_MS = 8_000L
    /** First network page: show whatever arrived (1 clip is enough); then error + retry. */
    const val FIRST_WAIT_MS = 6_000L
    const val POLL_MS = 300L

    /** YouTube-marked short-form (reel item / /shorts/ url), playable, not live. */
    fun keep(v: VideoItem): Boolean =
        v.url.isNotEmpty() && v.kind == 0 && v.isShortClip() && !v.live && !v.upcoming && v.unplayableBadge() == null

    fun kioskIds(all: Collection<String>): List<String> = all.filter { !it.equals(LIVE_KIOSK, ignoreCase = true) }

    data class Page(val items: List<VideoItem>, val search: Int = 0, val kiosk: Int = 0) {
        fun summary(n: Int): String = "Shorts หน้า $n: ค้นหา $search · มาแรง $kiosk"
    }

    /** One page: search and kiosk clips alternated, seen / hidden skipped, anti-streak that never empties the page. */
    fun composePage(
        search: List<VideoItem>,
        kiosk: List<VideoItem>,
        seen: Set<String>,
        hiddenVideos: Set<String> = emptySet(),
        hiddenChannels: Set<String> = emptySet(),
    ): Page {
        val picked = HashSet<String>()
        fun clean(list: List<VideoItem>) = ShortsLogic.dedupe(list).filter {
            val id = ShortsLogic.clipId(it.url)
            keep(it) && id.isNotEmpty() && id !in seen && it.url !in seen &&
                ShortsMixer.allowed(it, hiddenVideos, hiddenChannels) && picked.add(id)
        }
        val s = clean(search)
        val k = clean(kiosk)
        val mixed = ArrayList<VideoItem>()
        var i = 0
        while (mixed.size < PAGE && (i < s.size || i < k.size)) {
            s.getOrNull(i)?.let { if (mixed.size < PAGE) mixed += it }
            k.getOrNull(i)?.let { if (mixed.size < PAGE) mixed += it }
            i++
        }
        val items = ShortsAhead.spread(mixed)
        val fromKiosk = k.map { it.url }.toSet()
        val kc = items.count { it.url in fromKiosk }
        return Page(items, items.size - kc, kc)
    }
}
