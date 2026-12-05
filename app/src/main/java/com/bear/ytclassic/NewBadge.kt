package com.bear.ytclassic

/**
 * "ใหม่" badge rule shared by Home cards and Shorts: uploaded after the previous app open.
 * [previous] is computed at app start from the stored last-open time, then the stored value is
 * updated to now. A running process that was in the background for more than [SESSION_GAP_MS]
 * counts as a new open (previous = the open before it).
 */
object NewBadge {
    const val SESSION_GAP_MS = 30L * 60_000L
    private const val KEY = "last_open_at"

    data class Opens(val previous: Long, val lastOpen: Long)

    @Volatile var previous: Long = 0L
        private set
    private var state = Opens(0L, 0L)
    private var leftAt = 0L

    /** No badge without a known upload time or a known previous open (first run). */
    fun isNew(uploadedMs: Long, previousOpen: Long): Boolean =
        uploadedMs > 0 && previousOpen > 0 && uploadedMs > previousOpen

    fun isNew(v: VideoItem): Boolean = v.kind == 0 && !v.live && !v.upcoming && isNew(v.uploadedMs, previous)

    /** App start: previous = stored last open (read BEFORE it is overwritten), last open = now. */
    fun start(storedLastOpen: Long, now: Long): Opens = Opens(storedLastOpen, now)

    /** Coming back to the foreground after [leftAt]; a long gap starts a new open. */
    fun foreground(cur: Opens, leftAt: Long, now: Long): Opens =
        if (leftAt > 0 && now - leftAt > SESSION_GAP_MS) Opens(cur.lastOpen, now) else cur

    fun onAppStart(now: Long = System.currentTimeMillis()) {
        state = start(runCatching { Prefs.p.getLong(KEY, 0L) }.getOrDefault(0L), now)
        previous = state.previous
        runCatching { Prefs.p.edit().putLong(KEY, now).apply() }
    }

    fun onForeground(now: Long = System.currentTimeMillis()) {
        val next = foreground(state, leftAt, now)
        if (next !== state) {
            state = next
            previous = next.previous
            runCatching { Prefs.p.edit().putLong(KEY, now).apply() }
        }
    }

    fun onBackground(now: Long = System.currentTimeMillis()) { leftAt = now }
}
