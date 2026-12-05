package com.bear.ytclassic

import org.json.JSONArray

/**
 * Shown or watched Shorts, persisted by videoId across process restarts.
 * Cap keeps the list from growing without bound (oldest dropped first).
 * 6.3.6b: each id carries the day it was seen ("id:day") and expires after [EXPIRE_DAYS], so the feed
 * is not left with only old clips forever; clips that keep failing are kept for good ("id:-1").
 * Old plain-id entries count as seen today.
 */
object ShortsSeen {
    const val KEY = "shorts_seen_ids"
    const val CAP = 2000
    const val EXPIRE_DAYS = 30L
    const val FOREVER = -1L

    /** id -> epoch day seen ([FOREVER] = never expires), oldest first. */
    private val ids = LinkedHashMap<String, Long>()
    @Volatile private var ready = false

    fun today(nowMs: Long = System.currentTimeMillis()): Long = nowMs / 86_400_000L

    @Synchronized
    private fun ensure() {
        if (ready) return
        ready = true
        runCatching {
            val raw = PrefsBatch.getString(KEY, "[]")
            synchronized(ids) { ids.clear(); ids.putAll(decode(raw, today())) }
        }
    }

    fun snapshot(): Set<String> {
        ensure()
        synchronized(ids) { return LinkedHashSet(ids.keys) }
    }

    fun contains(url: String): Boolean {
        val id = ShortsLogic.clipId(url)
        if (id.isEmpty()) return false
        ensure()
        synchronized(ids) { return id in ids }
    }

    fun mark(url: String) = put(url, today())

    /** Never shown again (unavailable or failing clip). */
    fun markBad(url: String) = put(url, FOREVER)

    private fun put(url: String, day: Long) {
        val id = ShortsLogic.clipId(url)
        if (id.isEmpty()) return
        ensure()
        synchronized(ids) {
            val keep = if (ids[id] == FOREVER) FOREVER else day
            ids.remove(id)
            ids[id] = keep
            while (ids.size > CAP) ids.remove(ids.keys.first())
            persist()
        }
    }

    fun encode(entries: Map<String, Long>): String = JSONArray(entries.map { (id, d) -> "$id:$d" }).toString()

    /** Entries still valid on [today]; plain ids (before 6.3.6b) start counting from [today]. */
    fun decode(raw: String, today: Long): LinkedHashMap<String, Long> {
        val out = LinkedHashMap<String, Long>()
        val a = runCatching { JSONArray(raw) }.getOrNull() ?: return out
        for (i in 0 until a.length()) {
            val e = a.optString(i)
            if (e.isEmpty()) continue
            val cut = e.lastIndexOf(':')
            val id = if (cut > 0) e.substring(0, cut) else e
            val day = if (cut > 0) e.substring(cut + 1).toLongOrNull() ?: today else today
            if (id.isEmpty() || expired(day, today)) continue
            out.remove(id)
            out[id] = day
        }
        return out
    }

    fun expired(day: Long, today: Long): Boolean = day != FOREVER && today - day >= EXPIRE_DAYS

    private fun persist() {
        PrefsBatch.putString(KEY) { synchronized(ids) { encode(ids) } }
    }
}
