package com.bear.ytclassic

/**
 * Who uploaded a video, for avatar / name / channel link. A list built from one channel
 * (subscription feed, channel Shorts tab) may contain videos of other uploaders (collabs,
 * reposts): the source channel's avatar and name are only a fallback for its own videos.
 */
object ChannelOwner {
    private val idRe = Regex("/channel/(UC[A-Za-z0-9_-]{22})")
    private val handleRe = Regex("/(@[^/?#]+)")

    /** Comparable form of a channel URL: the UC id, else the @handle, else the bare path. */
    fun key(url: String?): String? {
        val u = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        idRe.find(u)?.let { return it.groupValues[1] }
        handleRe.find(u)?.let { return it.groupValues[1].lowercase() }
        return u.substringBefore('?').substringBefore('#').trimEnd('/')
            .replace(Regex("^https?://(www\\.|m\\.)?"), "").lowercase()
    }

    fun sameChannel(a: String?, b: String?): Boolean {
        val ka = key(a) ?: return false
        return ka == key(b)
    }

    /** True when [v] has no uploader of its own or is the source channel's own video. */
    fun isOwnOrUnknown(v: VideoItem, sourceUrl: String): Boolean =
        v.channelUrl.isNullOrBlank() || sameChannel(v.channelUrl, sourceUrl)

    /** Subscription feed: fill the subscribed channel's name / avatar only into its own videos. */
    fun fillFromSource(v: VideoItem, sourceUrl: String, sourceName: String, sourceAvatar: String?): VideoItem =
        if (isOwnOrUnknown(v, sourceUrl)) {
            v.copy(channel = v.channel.ifBlank { sourceName }, channelUrl = v.channelUrl ?: sourceUrl, avatar = v.avatar ?: sourceAvatar)
        } else v

    /**
     * Avatar to show once the real uploader is known: its own avatar, else the list item's
     * avatar only if that item already belonged to the same uploader (never another channel's).
     */
    fun pickAvatar(realAvatar: String?, realUrl: String?, itemAvatar: String?, itemUrl: String?): String? =
        realAvatar?.takeIf { it.isNotBlank() }
            ?: itemAvatar?.takeIf { realUrl.isNullOrBlank() || sameChannel(realUrl, itemUrl) }
}
