package com.bear.ytclassic

/**
 * Channel shown on a Shorts page. Channel-tab items are stamped with the channel we asked for
 * (placeholder only); once StreamInfo arrives its uploader name / url / avatar win.
 */
object ShortsOwner {
    data class Owner(val name: String, val url: String?, val avatar: String?)

    fun resolve(item: VideoItem, clipName: String?, clipUrl: String?, clipAvatar: String?, cachedAvatar: String?): Owner {
        val url = clipUrl?.takeIf { it.isNotBlank() } ?: item.channelUrl
        val name = clipName?.takeIf { it.isNotBlank() }
            ?: item.channel.takeIf { clipUrl.isNullOrBlank() || ChannelOwner.sameChannel(clipUrl, item.channelUrl) }
            ?: ""
        val avatar = clipAvatar?.takeIf { it.isNotBlank() } ?: cachedAvatar
            ?: ChannelOwner.pickAvatar(null, clipUrl, item.avatar, item.channelUrl)
        return Owner(name, url, avatar)
    }
}
