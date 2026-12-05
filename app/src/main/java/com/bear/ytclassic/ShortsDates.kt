package com.bear.ytclassic

import kotlinx.coroutines.CancellationException

/**
 * Upload times for Shorts. NewPipeExtractor 0.27.1 gives NO upload date for Shorts-tab items
 * (YoutubeReelInfoItemExtractor / YoutubeShortsLockupInfoItemExtractor: getUploadDate() = null),
 * but StreamInfo.uploadDate has one (approximate for some clips; used as given). So the newest
 * clips of every channel are dated through [ShortsStreamCache] (one StreamInfo each, cached).
 */
object ShortsDates {
    /** At most this many clips per channel are dated. */
    const val MAX_PER_CHANNEL = 4
    /** Keep dating the next clip of a channel only while the previous one is this recent. */
    const val RECENT_MS = 7L * 86_400_000L
    private const val CAP = 600

    private val byId = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Long>?) = size > CAP
    }

    @Synchronized fun get(url: String): Long = byId[ShortsLogic.clipId(url)] ?: 0L
    @Synchronized fun put(url: String, ms: Long) { if (ms > 0) byId[ShortsLogic.clipId(url)] = ms }

    /** First clip is always dated; the next ones only while the channel is posting recently. */
    fun shouldDateNext(datedSoFar: Int, previousMs: Long, now: Long): Boolean =
        datedSoFar < MAX_PER_CHANNEL && (datedSoFar == 0 || (previousMs > 0 && now - previousMs <= RECENT_MS))

    /** [items] (channel tab order, newest first) with upload times filled where known. */
    suspend fun date(items: List<VideoItem>, now: Long = System.currentTimeMillis()): List<VideoItem> {
        val out = items.toMutableList()
        var dated = 0
        var prev = 0L
        for (i in out.indices) {
            val v = out[i]
            var ms = if (v.uploadedMs > 0) v.uploadedMs else get(v.url)
            if (ms <= 0 && shouldDateNext(dated, prev, now)) ms = fetch(v.url)
            if (ms > 0) { out[i] = v.copy(uploadedMs = ms); dated++; prev = ms }
            else break // first undated clip: the rest of this channel stays undated
        }
        return out
    }

    private suspend fun fetch(url: String): Long = try {
        val ms = kotlinx.coroutines.withTimeoutOrNull(7_000) { ShortsStreamCache.getOrFetch(url).uploadDate?.instant?.toEpochMilli() ?: 0L } ?: 0L
        put(url, ms)
        ms
    } catch (e: CancellationException) { throw e } catch (e: Throwable) { 0L }
}
