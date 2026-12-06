package com.bear.ytclassic

import java.net.URLDecoder

/** What a YouTube link shared into the app points to (6.3.9). */
sealed class SharedLink {
    /** A video; [short] for /shorts/ links, [startSec] from t= / start= (0 = from the resume point). */
    data class Video(val id: String, val short: Boolean = false, val startSec: Int = 0) : SharedLink() {
        val url get() = if (short) "https://www.youtube.com/shorts/$id" else "https://www.youtube.com/watch?v=$id"
    }
    data class Playlist(val id: String) : SharedLink() {
        val url get() = "https://www.youtube.com/playlist?list=$id"
    }
    data class Channel(val url: String) : SharedLink()
    /** list=WL / LL: an account's own list, readable only when signed in. */
    object PrivateList : SharedLink()
    object Unsupported : SharedLink()
}

/**
 * Pure parser for text shared from other apps (ACTION_SEND text/plain). The extractor alone loses
 * v= when a link also has list=, reads /results as a channel, drops t= and can't tell /shorts/ apart,
 * so the shape is decided here (refs/proposal-6.3.9.md item 1).
 */
object SharedLinkParser {
    private val urlRe = Regex("""(?i)(?:https?://)?(?:[a-z0-9-]+\.)*(?:youtube\.com|youtu\.be|youtube-nocookie\.com)(?:[/?#][^\s<>"']*)?""")
    private val idRe = Regex("[A-Za-z0-9_-]{11}")
    private val ucRe = Regex("UC[A-Za-z0-9_-]{22}")
    private val listRe = Regex("[A-Za-z0-9_-]{2,64}")
    private val nameRe = Regex("[A-Za-z0-9_.-]{1,100}")
    /** First path segments that are site pages, never a legacy channel name. */
    private val notChannel = setOf(
        "results", "feed", "hashtag", "playlist", "watch", "shorts", "live", "embed", "v", "e", "channel", "c", "user",
        "account", "premium", "gaming", "music", "kids", "about", "t", "howyoutubeworks", "redirect", "signin", "logout",
        "upload", "studio", "store", "attribution_link", "oembed", "s", "api", "post", "source", "trending", "tv", "index",
    )

    /** First link in [text] that points at something the app can open. */
    fun parse(text: String?): SharedLink {
        if (text.isNullOrBlank()) return SharedLink.Unsupported
        var private = false
        for (m in urlRe.findAll(text)) {
            when (val r = parseUrl(m.value.trimEnd('.', ',', ')', ']', '!', '?'))) {
                SharedLink.Unsupported -> {}
                SharedLink.PrivateList -> private = true
                else -> return r
            }
        }
        return if (private) SharedLink.PrivateList else SharedLink.Unsupported
    }

    fun parseUrl(raw: String): SharedLink {
        var s = raw.trim()
        s = s.replaceFirst(Regex("(?i)^https?://"), "")
        val hostEnd = s.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) s.length else it }
        val host = s.substring(0, hostEnd).lowercase().removePrefix("www.").removePrefix("m.").removePrefix("music.")
        val rest = s.substring(hostEnd)
        val fragment = rest.substringAfter('#', "")
        val beforeFrag = rest.substringBefore('#')
        val path = beforeFrag.substringBefore('?')
        val query = params(beforeFrag.substringAfter('?', "")) + params(fragment)
        val segs = path.split('/').filter { it.isNotEmpty() }
        val start = startSec(query)
        if (host == "youtu.be") return video(segs.firstOrNull(), false, start)
        if (host != "youtube.com" && host != "youtube-nocookie.com") return SharedLink.Unsupported
        val first = segs.firstOrNull()?.lowercase() ?: return SharedLink.Unsupported
        return when {
            first == "watch" -> query["v"]?.let { video(it, false, start) }?.takeIf { it != SharedLink.Unsupported } ?: list(query["list"])
            first == "attribution_link" -> query["u"]?.takeIf { it.startsWith("/") }?.let { parseUrl("https://www.youtube.com$it") } ?: SharedLink.Unsupported
            first == "shorts" -> video(segs.getOrNull(1), true, start)
            first == "live" || first == "v" || first == "e" -> video(segs.getOrNull(1), false, start)
            first == "embed" -> if (segs.getOrNull(1) == "videoseries") list(query["list"]) else video(segs.getOrNull(1), false, start)
            first == "playlist" -> list(query["list"])
            first.startsWith("@") -> SharedLink.Channel("https://www.youtube.com/${segs[0]}")
            first == "channel" -> segs.getOrNull(1)?.takeIf { ucRe.matches(it) }?.let { SharedLink.Channel("https://www.youtube.com/channel/$it") } ?: SharedLink.Unsupported
            first == "c" || first == "user" -> segs.getOrNull(1)?.takeIf { nameRe.matches(it) }?.let { SharedLink.Channel("https://www.youtube.com/$first/$it") } ?: SharedLink.Unsupported
            first !in notChannel && segs.size <= 2 && nameRe.matches(segs[0]) -> SharedLink.Channel("https://www.youtube.com/${segs[0]}")
            else -> SharedLink.Unsupported
        }
    }

    private fun video(id: String?, short: Boolean, start: Int): SharedLink =
        if (id != null && idRe.matches(id)) SharedLink.Video(id, short, start) else SharedLink.Unsupported

    private fun list(id: String?): SharedLink = when {
        id == null || !listRe.matches(id) -> SharedLink.Unsupported
        id == "WL" || id == "LL" || id == "LM" -> SharedLink.PrivateList
        id.startsWith("RD") -> SharedLink.Unsupported // a mix needs its video (v=)
        else -> SharedLink.Playlist(id)
    }

    private fun params(q: String): Map<String, String> = q.split('&').mapNotNull { p ->
        val k = p.substringBefore('=', "").ifEmpty { return@mapNotNull null }
        k to runCatching { URLDecoder.decode(p.substringAfter('='), "UTF-8") }.getOrDefault(p.substringAfter('='))
    }.toMap()

    private fun startSec(q: Map<String, String>): Int = timeSec(q["t"] ?: q["start"] ?: q["time_continue"])

    /** "90", "90s", "1m30s", "1h2m3s", "01:30" -> seconds; anything else -> 0. */
    fun timeSec(raw: String?): Int {
        val t = raw?.trim()?.lowercase()?.ifEmpty { null } ?: return 0
        t.toIntOrNull()?.let { return it.coerceAtLeast(0) }
        if (Regex("\\d{1,2}(:\\d{1,2}){1,2}").matches(t)) return t.split(':').fold(0) { acc, p -> acc * 60 + p.toInt() }
        val m = Regex("(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?").matchEntire(t) ?: return 0
        if (m.value.isEmpty()) return 0
        val (h, mi, se) = m.destructured
        return (h.toIntOrNull() ?: 0) * 3600 + (mi.toIntOrNull() ?: 0) * 60 + (se.toIntOrNull() ?: 0)
    }

    /** Canonical playlist URL (list id) so saved playlists match however they were opened. */
    fun canonicalPlaylist(url: String): String {
        val id = Regex("[?&]list=([A-Za-z0-9_-]+)").find(url)?.groupValues?.get(1) ?: return url
        return "https://www.youtube.com/playlist?list=$id"
    }
}
