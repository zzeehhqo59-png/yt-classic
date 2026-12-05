package com.bear.ytclassic

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Batches frequent SharedPreferences writes (Shorts seen list, Shorts cache): the newest value per key
 * is written once every [DELAY_MS] and when the app goes to the background, instead of one apply() +
 * a full JSON string per swipe (every apply() queues the string in QueuedWork until written).
 */
object PrefsBatch {
    const val DELAY_MS = 3_000L
    private val lock = Any()
    private val pending = LinkedHashMap<String, () -> String>()
    private var scheduled = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun putString(key: String, value: () -> String) {
        synchronized(lock) {
            pending[key] = value
            if (scheduled) return
            scheduled = true
        }
        scope.launch { delay(DELAY_MS); flush() }
    }

    /** Latest value, including one not written yet. */
    fun getString(key: String, def: String): String {
        val s = synchronized(lock) { pending[key] }
        return runCatching { s?.invoke() ?: Prefs.p.getString(key, def) ?: def }.getOrDefault(def)
    }

    fun pendingCount(): Int = synchronized(lock) { pending.size }

    fun flush() {
        val batch = synchronized(lock) { LinkedHashMap(pending).also { pending.clear(); scheduled = false } }
        if (batch.isEmpty()) return
        runCatching {
            val e = Prefs.p.edit()
            for ((k, v) in batch) e.putString(k, v())
            e.apply()
        }
    }
}
