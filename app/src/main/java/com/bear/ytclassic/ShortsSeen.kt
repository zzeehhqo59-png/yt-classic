package com.bear.ytclassic

import org.json.JSONArray

/**
 * Shown or watched Shorts, persisted by videoId across process restarts.
 * Cap keeps the list from growing without bound (oldest dropped first).
 */
object ShortsSeen {
    const val KEY = "shorts_seen_ids"
    const val CAP = 2000

    private val ids = LinkedHashSet<String>()
    @Volatile private var ready = false

    @Synchronized
    private fun ensure() {
        if (ready) return
        ready = true
        runCatching {
            val raw = Prefs.p.getString(KEY, "[]") ?: "[]"
            ids.clear()
            ids.addAll(decode(raw))
        }
    }

    fun snapshot(): Set<String> {
        ensure()
        synchronized(ids) { return LinkedHashSet(ids) }
    }

    fun contains(url: String): Boolean {
        val id = ShortsLogic.clipId(url)
        if (id.isEmpty()) return false
        ensure()
        synchronized(ids) { return id in ids }
    }

    fun mark(url: String) {
        val id = ShortsLogic.clipId(url)
        if (id.isEmpty()) return
        ensure()
        synchronized(ids) {
            if (ids.contains(id)) ids.remove(id)
            ids.add(id)
            while (ids.size > CAP) ids.remove(ids.first())
            persist()
        }
    }

    fun encode(list: Collection<String>): String = JSONArray(list.toList()).toString()

    fun decode(raw: String): List<String> = buildList {
        val a = runCatching { JSONArray(raw) }.getOrNull() ?: return@buildList
        for (i in 0 until a.length()) {
            val id = a.optString(i)
            if (id.isNotEmpty()) add(id)
        }
    }

    private fun persist() {
        runCatching { Prefs.p.edit().putString(KEY, encode(ids)).apply() }
    }
}
