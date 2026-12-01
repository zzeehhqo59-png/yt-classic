package com.bear.ytclassic

import java.util.Random

/**
 * Pure rules for the imitated endless Shorts discover feed: fill first so the
 * pager is swipeable immediately, related items loaded in the background and
 * appended, subscriptions only a small minority, skip seen and hidden.
 */
object ShortsDiscover {
    const val PAGE = 8
    const val SUB_SHARE = 0.15f
    const val SEED_CAP = 24
    const val HASH_QUERY = "#shorts"
    /** "videos" drops Shorts on YouTube; "all" keeps them for [ShortsFeed.onlyShorts]. */
    const val FILL_FILTER = "all"
    const val SUB_SOURCE_CAP = 8
    /** First-page fill (trending / #shorts / shorts search) must not wait on related. */
    const val FILL_TIMEOUT_MS = 8_000L
    /** First network page: show whatever arrived; then error+retry instead of a long spinner. */
    const val FIRST_WAIT_MS = 6_000L
    const val SUB_TIMEOUT_MS = 4_000L
    const val RELATED_WAIT_MS = 300L

    fun seedUrls(
        current: List<VideoItem>,
        finished: List<VideoItem>,
        liked: List<VideoItem>,
        watched: List<VideoItem>,
    ): List<String> {
        val out = LinkedHashSet<String>()
        for (list in listOf(current, finished, liked, watched)) {
            for (v in list) if (v.isShortClip() && v.url.isNotEmpty()) out.add(v.url)
            if (out.size >= SEED_CAP) break
        }
        return out.take(SEED_CAP)
    }

    /** Max subscription clips on a page of [pageSize] (≤ 15%, never a majority). */
    fun subQuota(pageSize: Int): Int {
        if (pageSize <= 0) return 0
        val cap = kotlin.math.floor(pageSize * SUB_SHARE).toInt()
        return cap.coerceIn(0, pageSize / 2)
    }

    fun compose(
        related: List<VideoItem>,
        fill: List<VideoItem>,
        subs: List<VideoItem>,
        seen: Set<String>,
        hiddenVideos: Set<String> = emptySet(),
        hiddenChannels: Set<String> = emptySet(),
        random: Random = Random(),
    ): List<VideoItem> {
        fun clean(list: List<VideoItem>, extra: Set<String> = emptySet()) =
            ShortsLogic.dedupe(list).filter {
                it.url !in seen && it.url !in extra && ShortsMixer.allowed(it, hiddenVideos, hiddenChannels)
            }
        val r = clean(related)
        val used = r.map { it.url }.toSet()
        val f = clean(fill, used)
        val used2 = used + f.map { it.url }
        val s = clean(subs, used2)
        val body = (r + f).take(PAGE)
        val quota = subQuota(PAGE).coerceAtMost(s.size)
        val room = (PAGE - body.size).coerceAtLeast(0)
        val subTake = s.take(minOf(quota, if (room > 0) room else quota)).let { taken ->
            if (taken.isEmpty()) emptyList()
            else taken
        }
        val main = if (subTake.isEmpty()) body else body.take(PAGE - subTake.size)
        val mixed = ArrayList(main)
        // Spread the few subscription clips through the page instead of appending a block.
        if (subTake.isNotEmpty() && mixed.isNotEmpty()) {
            val step = (mixed.size + 1).coerceAtLeast(1)
            subTake.forEachIndexed { i, v ->
                val at = ((i + 1) * step / (subTake.size + 1)).coerceIn(0, mixed.size)
                mixed.add(at, v)
            }
        } else {
            mixed += subTake
        }
        return ShortsMixer.mix(listOf(mixed), emptySet(), random, hiddenVideos, hiddenChannels)
    }
}
