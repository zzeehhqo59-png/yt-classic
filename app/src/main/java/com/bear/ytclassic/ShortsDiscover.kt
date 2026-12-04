package com.bear.ytclassic

/**
 * Pure rules for the Shorts discover feed: YouTube-marked short-form only
 * (related of current / finished / liked / watched, plus ChannelTabs.SHORTS
 * of watched channels and subscriptions). Already-shown and hidden clips
 * are skipped. Related of the user's interests ranks first.
 */
object ShortsDiscover {
    const val PAGE = 8
    const val SUB_SHARE = 0.15f
    const val SEED_CAP = 24
    const val SUB_SOURCE_CAP = 8
    const val CHANNEL_SOURCE_CAP = 8
    const val FILL_TIMEOUT_MS = 8_000L
    /** First network page: show whatever arrived; then error+retry instead of a long spinner. */
    const val FIRST_WAIT_MS = 6_000L
    const val SUB_TIMEOUT_MS = 4_000L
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
        channels: List<VideoItem>,
        subs: List<VideoItem>,
        seen: Set<String>,
        hiddenVideos: Set<String> = emptySet(),
        hiddenChannels: Set<String> = emptySet(),
        @Suppress("UNUSED_PARAMETER") random: java.util.Random? = null,
    ): List<VideoItem> {
        fun seenOf(v: VideoItem) = ShortsLogic.clipId(v.url)
        fun clean(list: List<VideoItem>, extra: Set<String> = emptySet()) =
            ShortsLogic.dedupe(list).filter {
                val id = seenOf(it)
                id.isNotEmpty() && id !in seen && it.url !in seen && id !in extra &&
                    ShortsMixer.allowed(it, hiddenVideos, hiddenChannels)
            }
        val r = clean(related)
        val used = r.map { seenOf(it) }.toSet()
        val f = clean(channels, used)
        val used2 = used + f.map { seenOf(it) }
        val s = clean(subs, used2)
        val body = (r + f).take(PAGE)
        val quota = subQuota(PAGE).coerceAtMost(s.size)
        val room = (PAGE - body.size).coerceAtLeast(0)
        val subTake = s.take(minOf(quota, if (room > 0) room else quota))
        val main = if (subTake.isEmpty()) body else body.take(PAGE - subTake.size)
        val mixed = ArrayList(main)
        if (subTake.isNotEmpty() && mixed.isNotEmpty()) {
            val step = (mixed.size + 1).coerceAtLeast(1)
            subTake.forEachIndexed { i, v ->
                val at = ((i + 1) * step / (subTake.size + 1)).coerceIn(0, mixed.size)
                mixed.add(at, v)
            }
        } else {
            mixed += subTake
        }
        // never two from the same channel in a row; held clips are requeued by the pager
        return ShortsSpread.spread(ShortsLogic.dedupe(mixed))
    }
}
