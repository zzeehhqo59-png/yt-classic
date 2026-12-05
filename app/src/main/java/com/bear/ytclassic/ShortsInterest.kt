package com.bear.ytclassic

/** Interest search queries for Shorts, built from titles he watched / liked ("<topic> #shorts"). */
object ShortsInterest {
    const val MAX_QUERIES = 4
    private val url = Regex("https?://\\S+")
    private val tag = Regex("[#@]\\S+")
    private val bracket = Regex("[\\[(（【「].*?[\\])）】」]")
    private val notWord = Regex("[^\\p{L}\\p{N}\\p{M} ]")
    private val spaces = Regex("\\s+")

    /** First words of a title without hashtags, links, brackets and symbols; null when too short. */
    fun topic(title: String): String? {
        var t = title.replace(url, " ").replace(tag, " ").replace(bracket, " ")
        t = t.split('|', '｜', '-', '–', '—', ':', '/').firstOrNull { it.isNotBlank() } ?: return null
        t = t.replace(notWord, " ").replace(spaces, " ").trim()
        val q = t.split(' ').filter { it.isNotBlank() }.take(4).joinToString(" ").take(40).trim()
        return q.takeIf { it.length >= 3 }
    }

    fun queries(titles: List<String>, max: Int = MAX_QUERIES): List<String> =
        titles.mapNotNull { topic(it) }.distinctBy { it.lowercase() }.take(max).map { "$it #shorts" }

    /** Search results kept for Shorts: YouTube-marked short-form only (reel item / /shorts/ url), playable, not live. */
    fun keep(v: VideoItem): Boolean = v.url.isNotEmpty() && v.isShortClip() && v.unplayableBadge() == null && !v.live && v.kind == 0
}
