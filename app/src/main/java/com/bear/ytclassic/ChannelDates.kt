package com.bear.ytclassic

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.time.OffsetDateTime

/**
 * Upload times for Shorts (6.3.4). NewPipeExtractor 0.27.1 gives no upload date for Shorts-tab
 * items, so the channel uploads feed (youtube.com/feeds/videos.xml?channel_id=UC...) is used:
 * one small request per channel (~30-60 KB) with the 15 newest uploads, Shorts included
 * (checked against the Shorts tab). Entries are parsed to videoId -> published time; nothing else
 * is kept. The cache is bounded by channels and entries, so memory stays small.
 */
object ChannelDates {
    const val MAX_CHANNELS = 64
    const val MAX_ENTRIES = 30
    const val MAX_BYTES = 192 * 1024
    const val TTL_MS = 15L * 60_000L
    /** A failed channel is not retried for this long. */
    const val FAIL_TTL_MS = 3L * 60_000L
    private const val BASE = "https://www.youtube.com/feeds/videos.xml?channel_id="
    private val UC = Regex("UC[0-9A-Za-z_-]{22}")

    private class Ent(val at: Long, val ok: Boolean, val dates: Map<String, Long>)

    private val cache = object : LinkedHashMap<String, Ent>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Ent>?) = size > MAX_CHANNELS
    }

    fun channelId(url: String?): String? = url?.let { UC.find(it)?.value }

    @Synchronized fun cacheSize(): Int = cache.size

    @Synchronized private fun fresh(id: String, now: Long): Map<String, Long>? {
        val e = cache[id] ?: return null
        val ttl = if (e.ok) TTL_MS else FAIL_TTL_MS
        return if (now - e.at <= ttl) e.dates else null
    }

    @Synchronized internal fun store(id: String, ok: Boolean, dates: Map<String, Long>, now: Long) {
        cache[id] = Ent(now, ok, dates)
    }

    @Synchronized fun clear() = cache.clear()

    /** videoId -> published epoch ms of a channel's newest uploads; empty if unavailable. Never throws. */
    suspend fun forChannel(channelUrl: String?): Map<String, Long> {
        val id = channelId(channelUrl) ?: return emptyMap()
        val now = System.currentTimeMillis()
        fresh(id, now)?.let { return it }
        return try {
            val xml = withContext(Dispatchers.IO) { download(id) }
            val dates = parse(xml)
            store(id, dates.isNotEmpty(), dates, now)
            dates
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            store(id, false, emptyMap(), now)
            emptyMap()
        }
    }

    /** Fills uploadedMs for items without one; the rest stays undated. */
    fun apply(items: List<VideoItem>, dates: Map<String, Long>): List<VideoItem> =
        if (dates.isEmpty()) items
        else items.map { v -> if (v.uploadedMs > 0) v else dates[ShortsLogic.clipId(v.url)]?.let { v.copy(uploadedMs = it) } ?: v }

    private fun download(id: String): String {
        val req = Request.Builder().url(BASE + id).header("User-Agent", DownloaderImpl.USER_AGENT).build()
        DownloaderImpl.instance.client.newBuilder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
            .newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("feed ${r.code}")
                val src = r.body.byteStream()
                val out = java.io.ByteArrayOutputStream(48 * 1024)
                val buf = ByteArray(8192)
                while (out.size() < MAX_BYTES) {
                    val n = src.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                return out.toString("UTF-8")
            }
    }

    /**
     * Minimal scan of the Atom feed: for every <entry>, <yt:videoId> and <published>. A string scanner
     * (no DOM, no extra library) that keeps only the first [MAX_ENTRIES] pairs.
     */
    fun parse(xml: String): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        var pos = 0
        while (out.size < MAX_ENTRIES) {
            val s = xml.indexOf("<entry>", pos)
            if (s < 0) break
            val e = xml.indexOf("</entry>", s).let { if (it < 0) xml.length else it }
            val vid = tag(xml, "yt:videoId", s, e)
            val pub = tag(xml, "published", s, e)
            val ms = pub?.let { runCatching { OffsetDateTime.parse(it.trim()).toInstant().toEpochMilli() }.getOrNull() }
            if (!vid.isNullOrBlank() && ms != null && ms > 0) out[vid.trim()] = ms
            pos = e + 1
        }
        return out
    }

    private fun tag(xml: String, name: String, from: Int, to: Int): String? {
        val open = "<$name>"
        val a = xml.indexOf(open, from)
        if (a < 0 || a >= to) return null
        val b = xml.indexOf("</$name>", a + open.length)
        if (b < 0 || b > to) return null
        return xml.substring(a + open.length, b)
    }
}
