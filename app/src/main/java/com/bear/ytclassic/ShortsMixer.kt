package com.bear.ytclassic

import java.util.Random

/**
 * Imitates a "random" Shorts feed without a global extractor API:
 * shuffle a mix of source buckets, drop duplicates and already-seen URLs
 * (this session + watch history).
 */
object ShortsMixer {
    fun seenSet(session: Collection<String>, historyUrls: Collection<String>): MutableSet<String> {
        val out = LinkedHashSet<String>()
        out.addAll(session)
        out.addAll(historyUrls)
        return out
    }

    fun allowed(v: VideoItem, hiddenVideos: Set<String>, hiddenChannels: Set<String>): Boolean =
        v.url.isNotEmpty() && v.url !in hiddenVideos && Recommender.channelKey(v) !in hiddenChannels

    fun mix(
        buckets: List<List<VideoItem>>,
        seen: Set<String>,
        random: Random,
        hiddenVideos: Set<String> = emptySet(),
        hiddenChannels: Set<String> = emptySet(),
    ): List<VideoItem> {
        val fresh = ShortsLogic.dedupe(buckets.flatten()).filter {
            it.url !in seen && allowed(it, hiddenVideos, hiddenChannels)
        }
        if (fresh.size <= 1) return fresh
        val out = ArrayList(fresh)
        // Fisher–Yates with the injected Random so tests are deterministic.
        for (i in out.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val tmp = out[i]
            out[i] = out[j]
            out[j] = tmp
        }
        return out
    }
}

/** URLs already shown or played in this process. */
object ShortsSeen {
    private val urls = LinkedHashSet<String>()
    fun snapshot(): Set<String> = LinkedHashSet(urls)
    fun mark(url: String) {
        if (url.isNotEmpty()) urls.add(url)
    }
}
