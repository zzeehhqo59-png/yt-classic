package com.bear.ytclassic

/**
 * Pure rules for the Shorts feed (6.3.2): ONLY ChannelTabs.SHORTS of subscribed
 * channels. Round-robin across channels (newest head first), YouTube-marked
 * short-form only, seen and hidden clips skipped, never the same channel twice
 * in a row unless only one channel has clips left.
 */
object ShortsDiscover {
    const val PAGE = 8
    /** Subscriptions whose Shorts tab is opened per step (more are opened as the buffer runs low). */
    const val OPEN_BATCH = 8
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
    data class Pick(val items: List<VideoItem>, val consumed: IntArray, val channels: Int) {
        fun summary(n: Int): String = "Shorts หน้า $n: ช่องที่ติดตาม ${items.size} คลิป จาก $channels ช่อง"
    }

    /**
     * One page by round-robin over per-channel buckets (each newest first). Each round visits
     * channels whose next clip is newest first; then anti-streak that never drops clips.
     */
    fun roundRobin(
        buckets: List<List<VideoItem>>,
        seen: Set<String>,
        hiddenVideos: Set<String> = emptySet(),
        hiddenChannels: Set<String> = emptySet(),
        max: Int = PAGE,
    ): Pick {
        val pos = IntArray(buckets.size)
        val picked = ArrayList<VideoItem>()
        val ids = HashSet<String>()
        fun ok(v: VideoItem): Boolean {
            val id = ShortsLogic.clipId(v.url)
            return keep(v) && id.isNotEmpty() && id !in seen && v.url !in seen &&
                ShortsMixer.allowed(v, hiddenVideos, hiddenChannels) && ids.add(id)
        }
        /** Advance bucket b past unusable items; return its next usable clip (not consumed yet). */
        fun head(b: Int): VideoItem? {
            val list = buckets[b]
            while (pos[b] < list.size) {
                val v = list[pos[b]]
                val id = ShortsLogic.clipId(v.url)
                val usable = keep(v) && id.isNotEmpty() && id !in seen && v.url !in seen && id !in ids &&
                    ShortsMixer.allowed(v, hiddenVideos, hiddenChannels)
                if (usable) return v
                pos[b]++
            }
            return null
        }
        while (picked.size < max) {
            val round = buckets.indices.mapNotNull { b -> head(b)?.let { b to it } }
            if (round.isEmpty()) break
            for ((b, v) in round.sortedByDescending { it.second.uploadedMs }) {
                if (picked.size >= max) break
                if (ok(v)) picked += v
                pos[b]++
            }
        }
        val items = ShortsSpread.spread(picked, dropHeld = false)
        val channels = items.mapNotNull { ShortsSpread.key(it) }.toSet().size
        return Pick(items, pos, channels)
    }
}
