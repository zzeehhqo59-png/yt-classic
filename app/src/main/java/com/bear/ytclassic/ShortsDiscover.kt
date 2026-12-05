package com.bear.ytclassic

/**
 * Pure rules for the Shorts discover feed: YouTube-marked short-form only.
 * Outside sources (related of his Shorts and normal videos, 2nd hop through
 * unknown channels, interest searches) fill the page; his own channels
 * (subscribed + watched, ChannelTabs.SHORTS or any source) are one pool
 * capped at [OWN_SHARE]. Already-shown and hidden clips are skipped.
 */
object ShortsDiscover {
    const val PAGE = 8
    /** Own channels (subscribed + watched) per page: 25% = 2 of 8. */
    const val OWN_SHARE = 0.25f
    /** Normal (non-Shorts) watched / liked videos used as related seeds. */
    const val NORMAL_SEEDS = 8
    /** Own-channel-only page allowed after this long without outside clips (never an empty feed). */
    const val OWN_FALLBACK_MS = 3_000L
    const val SEED_CAP = 24
    const val SUB_SOURCE_CAP = 8
    const val CHANNEL_SOURCE_CAP = 8
    const val FILL_TIMEOUT_MS = 8_000L
    /** First network page: show whatever arrived; then error+retry instead of a long spinner. */
    const val FIRST_WAIT_MS = 6_000L
    const val RELATED_WAIT_MS = 300L
    /** Brief hold on page 1 so related of his interests can beat watched-channel shorts. */
    const val RELATED_PREF_MS = 1_500L
    /** Related clips taken from one seed, so one channel's related list cannot fill a page. */
    const val RELATED_PER_SEED = 2

    fun seedUrls(
        current: List<VideoItem>,
        finished: List<VideoItem>,
        liked: List<VideoItem>,
        watched: List<VideoItem>,
        normal: List<VideoItem> = emptyList(),
    ): List<String> {
        val out = LinkedHashSet<String>()
        val shortCap = if (normal.isEmpty()) SEED_CAP else SEED_CAP - NORMAL_SEEDS
        for (list in listOf(current, finished, liked, watched)) {
            for (v in list) if (v.isShortClip() && v.url.isNotEmpty() && out.size < shortCap) out.add(v.url)
        }
        for (v in normal) {
            if (out.size >= SEED_CAP) break
            if (v.url.isNotEmpty() && v.kind == 0 && !v.live && !v.isShortClip()) out.add(v.url)
        }
        return out.take(SEED_CAP)
    }

    /** Max own-channel clips on a page of [pageSize] (25%, never a majority). */
    fun ownQuota(pageSize: Int): Int {
        if (pageSize <= 0) return 0
        return kotlin.math.floor(pageSize * OWN_SHARE).toInt().coerceIn(0, pageSize / 2)
    }

    data class Page(
        val items: List<VideoItem>,
        val related: Int = 0,
        val hop2: Int = 0,
        val search: Int = 0,
        val own: Int = 0,
        val fallback: Boolean = false,
    ) {
        fun summary(n: Int): String =
            "Shorts หน้า $n: แนะนำ $related · ต่อยอด $hop2 · ค้นหา $search · ช่องของคุณ $own" + if (fallback) " (สำรอง: ไม่มีคลิปจากภายนอก)" else ""
    }

    /**
     * One page. Clips from [ownKeys] channels count as own wherever they came from. Own clips are
     * at most [ownQuota]; only when there is no outside clip and [ownFallback] is set may own fill
     * the page (better than an empty feed).
     */
    fun composePage(
        related: List<VideoItem>,
        hop2: List<VideoItem>,
        search: List<VideoItem>,
        own: List<VideoItem>,
        ownKeys: Set<String>,
        seen: Set<String>,
        hiddenVideos: Set<String> = emptySet(),
        hiddenChannels: Set<String> = emptySet(),
        ownFallback: Boolean = false,
        keyOf: (VideoItem) -> String? = ShortsSpread::key,
    ): Page {
        val picked = HashSet<String>()
        fun clean(list: List<VideoItem>) = ShortsLogic.dedupe(list).filter {
            val id = ShortsLogic.clipId(it.url)
            id.isNotEmpty() && id !in seen && it.url !in seen && ShortsMixer.allowed(it, hiddenVideos, hiddenChannels) && picked.add(id)
        }
        fun isOwn(v: VideoItem) = keyOf(v)?.let { it in ownKeys } == true
        val sources = listOf(clean(related), clean(hop2), clean(search))
        val outside = ArrayList<Pair<Int, VideoItem>>()
        val ownPool = ArrayList<Pair<Int, VideoItem>>()
        sources.forEachIndexed { src, list -> list.forEach { v -> if (isOwn(v)) ownPool += 3 to v else outside += src to v } }
        clean(own).forEach { ownPool += 3 to it }
        val fallback = outside.isEmpty() && ownFallback
        val chosen: List<Pair<Int, VideoItem>> = when {
            fallback -> ownPool.take(PAGE)
            outside.isEmpty() -> emptyList()
            else -> {
                val ownTake = ownPool.take(ownQuota(PAGE))
                val main = outside.take(PAGE - ownTake.size)
                val mixed = ArrayList(main)
                val step = mixed.size + 1
                ownTake.forEachIndexed { i, v -> mixed.add(((i + 1) * step / (ownTake.size + 1)).coerceIn(0, mixed.size), v) }
                mixed
            }
        }
        val src = chosen.associate { it.second.url to it.first }
        // never two from the same channel in a row; held clips are requeued by the pager
        val items = ShortsSpread.spread(chosen.map { it.second }, keyOf = keyOf)
        fun count(s: Int) = items.count { src[it.url] == s }
        return Page(items, count(0), count(1), count(2), count(3), fallback)
    }
}
