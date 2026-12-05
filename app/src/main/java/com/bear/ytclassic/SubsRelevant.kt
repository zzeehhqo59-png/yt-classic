package com.bear.ytclassic

/**
 * เกี่ยวข้องที่สุด row of the การติดตาม feed (6.3.7, the 0.4.1 row). Candidates are the feed's videos:
 * not seen, uploaded in the last [DAYS] days ([FALLBACK_DAYS] when fewer than [MIN_ITEMS]), no Shorts,
 * live or upcoming, nothing hidden; best [RecScoring] score first, never the same channel twice in a row.
 */
object SubsRelevant {
    const val MAX_ITEMS = 10
    const val MIN_ITEMS = 4
    const val DAYS = 14L
    const val FALLBACK_DAYS = 30L
    const val UNDO_MS = 6_000
    private const val DAY_MS = 86_400_000L

    data class Cand(val v: VideoItem, val channelKey: String, val score: Double)
    /** Scored candidates + history (watched urls, watched fraction 0..1000) for the seen test and red bars. */
    data class Input(val cands: List<Cand>, val watched: Set<String>, val progress: Map<String, Int>) {
        fun seen(url: String) = seen(url, watched, progress)
    }

    /** A normal video with an upload time (Shorts, live, upcoming, channels and playlists never). */
    fun eligible(v: VideoItem): Boolean =
        v.kind == 0 && !v.live && !v.upcoming && !v.isShortClip() && v.uploadedMs > 0 && v.unplayableBadge() == null

    /** Seen = in history and not partly watched (partly watched ones stay, with their red bar). */
    fun seen(url: String, watched: Set<String>, progress: Map<String, Int>): Boolean =
        url in watched && (progress[url] ?: 0) !in 1..899

    fun pick(
        cands: List<Cand>,
        nowMs: Long,
        seen: (String) -> Boolean,
        hiddenUrls: Set<String> = emptySet(),
        hiddenChannels: Set<String> = emptySet(),
        max: Int = MAX_ITEMS,
    ): List<VideoItem> {
        val ok = cands.filter { eligible(it.v) && !seen(it.v.url) && it.v.url !in hiddenUrls && it.channelKey !in hiddenChannels }
        fun within(days: Long) = ok.filter { nowMs - it.v.uploadedMs <= days * DAY_MS }
        val pool = within(DAYS).takeIf { it.size >= MIN_ITEMS } ?: within(FALLBACK_DAYS)
        val left = pool.sortedByDescending { it.score }.toMutableList()
        val out = ArrayList<Cand>()
        while (out.size < max) {
            val i = left.indexOfFirst { c -> out.lastOrNull()?.channelKey != c.channelKey }
            if (i < 0) break
            out += left.removeAt(i)
        }
        return out.map { it.v }
    }
}
