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
    /** Every subscription's feed is read ahead (rotation), so the cache holds about all of them. */
    const val MAX_CHANNELS = 256
    const val MAX_ENTRIES = 30
    const val MAX_BYTES = 192 * 1024
    const val TTL_MS = 15L * 60_000L
    /** A failed channel is not retried for this long. */
    const val FAIL_TTL_MS = 3L * 60_000L
    const val REASON_TIMEOUT = "timeout"
    const val REASON_PARSE = "parse"
    const val REASON_NO_UC = "no UC id"
    const val REASON_COOLDOWN = "cooldown"
    const val REASON_OTHER = "other"
    /** Feed fine but with no entries / with none of this channel's listed Shorts (not failures). */
    const val KIND_EMPTY = "ฟีดว่าง"
    const val KIND_UNCOVERED = "ฟีดไม่ครอบคลุม"

    /** null = dates found; else [KIND_EMPTY], [KIND_UNCOVERED] or the failure reason. */
    fun kind(o: Outcome, matched: Int): String? = when {
        o.reason != null -> o.reason
        o.dates.isEmpty() -> KIND_EMPTY
        matched == 0 -> KIND_UNCOVERED
        else -> null
    }
    fun reasonHttp(code: Int) = "HTTP $code"

    data class Outcome(val dates: Map<String, Long>, val reason: String?)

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

    /** Peek every still-fresh successful feed (videoId → published). */
    @Synchronized fun allCached(now: Long = System.currentTimeMillis()): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for (e in cache.values) if (e.ok && now - e.at <= TTL_MS) out.putAll(e.dates)
        return out
    }

    /**
     * Why a feed attempt failed, or null on success. [body] is the raw response (may be HTML).
     * Empty but well-formed feeds are success (the channel simply has no uploads in the window).
     */
    fun classify(hasUc: Boolean, cooldown: Boolean, httpCode: Int?, timedOut: Boolean, body: String?, parsedCount: Int): String? = when {
        !hasUc -> REASON_NO_UC
        cooldown -> REASON_COOLDOWN
        timedOut -> REASON_TIMEOUT
        httpCode != null && httpCode !in 200..299 -> reasonHttp(httpCode)
        parsedCount > 0 -> null
        body != null && isFeedXml(body) -> null
        body != null || httpCode != null -> REASON_PARSE
        else -> REASON_OTHER
    }

    fun isFeedXml(body: String): Boolean {
        val t = body.trimStart()
        if (t.startsWith("<!") || t.contains("<html", ignoreCase = true)) return false
        return t.contains("<feed") || t.contains("<entry") || t.contains("<yt:videoId")
    }

    fun isTimeout(e: Throwable): Boolean {
        var c: Throwable? = e
        while (c != null) {
            val n = c.javaClass.simpleName
            val m = (c.message ?: "").lowercase()
            if (n.contains("Timeout", ignoreCase = true) || m.contains("timeout") || m.contains("timed out")) return true
            c = c.cause
        }
        return false
    }

    fun httpCodeOf(e: Throwable): Int? {
        val m = e.message ?: return null
        return Regex("feed (\\d{3})").find(m)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("HTTP (\\d{3})").find(m)?.groupValues?.get(1)?.toIntOrNull()
    }

    /** สำเร็จ X ช่อง · [ฟีดว่าง A ช่อง · ฟีดไม่ครอบคลุม B ช่อง ·] ล้มเหลว Y ช่อง (reason ×N · …) */
    fun formatStats(success: Int, all: Map<String, Int>): String {
        val notFail = listOf(KIND_EMPTY, KIND_UNCOVERED).mapNotNull { k -> all[k]?.takeIf { it > 0 }?.let { "$k $it ช่อง · " } }
        val reasons = all.filterKeys { it != KIND_EMPTY && it != KIND_UNCOVERED }
        val fail = reasons.values.sum()
        val body = if (fail == 0) "ล้มเหลว 0 ช่อง"
        else "ล้มเหลว $fail ช่อง (${reasons.entries.sortedBy { it.key }.joinToString(" · ") { (k, n) -> if (n == 1) k else "$k ×$n" }})"
        return "Shorts ฟีดวันลง: สำเร็จ $success ช่อง · ${notFail.joinToString("")}$body"
    }

    /** videoId -> published epoch ms of a channel's newest uploads; empty if unavailable. Never throws. */
    suspend fun forChannel(channelUrl: String?): Outcome {
        val id = channelId(channelUrl)
        if (id == null) return Outcome(emptyMap(), REASON_NO_UC)
        val now = System.currentTimeMillis()
        synchronized(this) {
            val e = cache[id]
            if (e != null) {
                val ttl = if (e.ok) TTL_MS else FAIL_TTL_MS
                if (now - e.at <= ttl) return if (e.ok) Outcome(e.dates, null) else Outcome(emptyMap(), REASON_COOLDOWN)
            }
        }
        return try {
            val xml = withContext(Dispatchers.IO) { download(id) }
            val dates = parse(xml)
            val reason = classify(true, false, 200, false, xml, dates.size)
            store(id, reason == null, dates, now)
            Outcome(dates, reason)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val reason = classify(true, false, httpCodeOf(e), isTimeout(e), null, 0)
            store(id, false, emptyMap(), now)
            Outcome(emptyMap(), reason)
        }
    }

    /** Fills uploadedMs for items without one; returns the same list if nothing changed. */
    fun apply(items: List<VideoItem>, dates: Map<String, Long>): List<VideoItem> {
        if (dates.isEmpty() || items.isEmpty()) return items
        var changed = false
        val out = items.map { v ->
            if (v.uploadedMs > 0) v
            else dates[ShortsLogic.clipId(v.url)]?.let { changed = true; v.copy(uploadedMs = it) } ?: v
        }
        return if (changed) out else items
    }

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
