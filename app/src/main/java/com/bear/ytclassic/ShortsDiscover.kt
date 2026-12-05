package com.bear.ytclassic

/**
 * Pure rules for the Shorts feed (6.3.2): ONLY ChannelTabs.SHORTS of subscribed
 * channels. Newest first across ALL channels (6.3.3), YouTube-marked short-form
 * only, seen and hidden clips skipped, never the same channel twice in a row
 * unless only one channel has clips left.
 */
object ShortsDiscover {
    const val PAGE = 8
    /** Shorts tabs open at the same time (memory: every open tab holds its parsed page). */
    const val OPEN_MAX = 8
    /** First batch of channels: the first page waits for these (then for at most [FIRST_GRACE_MS]). */
    const val OPEN_BATCH = OPEN_MAX
    /** How many more tabs may be opened now: never more than [OPEN_MAX] open in total. */
    fun toOpen(open: Int, queued: Int, max: Int = OPEN_MAX): Int = minOf(queued, (max - open).coerceAtLeast(0))
    /** After the first clip is ready, wait at most this long for RSS dates (never longer). */
    const val DATE_WAIT_MS = 1_500L
    /** After the first clip is ready, wait at most this long for the first batch to be dated. */
    const val FIRST_GRACE_MS = DATE_WAIT_MS
    /** Keep inserting fresher clips ahead for at most this many polls ([FRESH_POLL_MS] apart). */
    const val FRESH_POLLS = 40
    const val FRESH_POLL_MS = 1_500L
    /** Parallel Shorts-tab fetches. */
    const val PARALLEL = 4
    /** Refill a channel buffer below this many clips (if its tab has more pages). */
    const val CHANNEL_LOW = 2
    /** Later pages: wait at most this long for any channel. */
    const val FILL_TIMEOUT_MS = 8_000L
    /** First network page: show whatever arrived (1 clip is enough); then error + retry. */
    const val FIRST_WAIT_MS = 6_000L
    const val POLL_MS = 300L

    /** YouTube-marked short-form (reel item / /shorts/ url), playable, not live. */
    fun keep(v: VideoItem): Boolean =
        v.url.isNotEmpty() && v.kind == 0 && v.isShortClip() && !v.live && !v.upcoming && v.unplayableBadge() == null

    /** [consumed][i] = leading items of bucket i used (picked or skipped as seen / hidden / duplicate). */
    class Pick(val items: List<VideoItem>, val consumed: IntArray, val channels: Int) {
        fun summary(n: Int): String = "Shorts หน้า $n: ช่องที่ติดตาม ${items.size} คลิป จาก $channels ช่อง"
    }

    /**
     * One page, globally newest first across all channel buckets (each bucket in channel-tab order,
     * newest first). Dated clips come before undated ones; undated ones go in tab order, channels
     * with fewer picks first. Anti-streak: the next clip of the same channel as the previous one is
     * swapped for the newest clip of another channel; when only one channel has clips it shows anyway.
     * [before] = channel key of the clip just before this page. With [newerThan] only dated clips newer
     * than it are taken and older heads stay in their bucket (used to insert fresh clips ahead).
     */
    fun newestFirst(
        buckets: List<List<VideoItem>>,
        seen: Set<String>,
        hiddenVideos: Set<String> = emptySet(),
        hiddenChannels: Set<String> = emptySet(),
        max: Int = PAGE,
        before: String? = null,
        newerThan: Long? = null,
    ): Pick {
        val pos = IntArray(buckets.size)
        val taken = IntArray(buckets.size)
        val picked = ArrayList<VideoItem>()
        val ids = HashSet<String>()
        fun head(b: Int): VideoItem? {
            val list = buckets[b]
            while (pos[b] < list.size) {
                val v = list[pos[b]]
                val id = ShortsLogic.clipId(v.url)
                val usable = keep(v) && id.isNotEmpty() && id !in seen && v.url !in seen && id !in ids &&
                    ShortsMixer.allowed(v, hiddenVideos, hiddenChannels)
                if (usable) return if (newerThan == null || v.uploadedMs > newerThan) v else null
                pos[b]++
            }
            return null
        }
        var last = before
        while (picked.size < max) {
            val heads = buckets.indices.mapNotNull { b -> head(b)?.let { b to it } }
            if (heads.isEmpty()) break
            val order = heads.sortedWith(
                compareByDescending<Pair<Int, VideoItem>> { it.second.uploadedMs > 0 }
                    .thenByDescending { it.second.uploadedMs }
                    .thenBy { taken[it.first] }
                    .thenBy { it.first },
            )
            val (b, v) = order.firstOrNull { (_, c) -> ShortsSpread.key(c).let { k -> k == null || k != last } } ?: order.first()
            picked += v
            ids += ShortsLogic.clipId(v.url)
            pos[b]++; taken[b]++
            last = ShortsSpread.key(v)
        }
        val channels = picked.mapNotNull { ShortsSpread.key(it) }.toSet().size
        return Pick(picked, pos, channels)
    }

    /**
     * First Shorts page: show as soon as clips are ready AND dates are resolved (including a cache
     * hit). If dates are still in flight, wait at most [dateWaitMs] after the first clip appears;
     * never block longer.
     */
    fun firstPageReady(hasClips: Boolean, datesResolved: Boolean, waitedMs: Long, dateWaitMs: Long = DATE_WAIT_MS): Boolean {
        if (!hasClips) return false
        if (datesResolved) return true
        return waitedMs >= dateWaitMs
    }

    /**
     * Re-sort already-picked but not-yet-shown clips newest first (anti-streak vs [before],
     * usually the playing clip). Never drops an item. Used when RSS dates arrive later.
     */
    fun reorder(items: List<VideoItem>, before: String? = null): List<VideoItem> {
        if (items.size <= 1) return items
        val groups = LinkedHashMap<String, ArrayList<VideoItem>>()
        for (v in items) {
            val k = ShortsSpread.key(v) ?: ShortsLogic.clipId(v.url)
            groups.getOrPut(k) { ArrayList() }.add(v)
        }
        val out = newestFirst(groups.values.toList(), seen = emptySet(), max = items.size, before = before).items
        if (out.size == items.size) return out
        val have = out.map { ShortsLogic.clipId(it.url) }.toSet()
        return out + items.filter { ShortsLogic.clipId(it.url) !in have }
    }
}
