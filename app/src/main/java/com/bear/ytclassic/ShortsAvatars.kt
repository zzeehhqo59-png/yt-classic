package com.bear.ytclassic

/**
 * In-memory cache of Shorts channel avatars. Feed [org.schabi.newpipe.extractor.stream.StreamInfoItem]
 * often has no uploaderAvatars; we fill this from [org.schabi.newpipe.extractor.stream.StreamInfo]
 * (already fetched for playback) or, if still empty, [Repo.channel].
 */
object ShortsAvatars {
    private val byKey = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 64
    }

    @Synchronized fun get(videoUrl: String?, channelUrl: String?): String? =
        videoUrl?.let { byKey[it] } ?: channelUrl?.let { byKey[it] }

    @Synchronized fun put(videoUrl: String?, channelUrl: String?, avatar: String?) {
        if (avatar.isNullOrBlank()) return
        if (!videoUrl.isNullOrBlank()) byKey[videoUrl] = avatar
        if (!channelUrl.isNullOrBlank()) byKey[channelUrl] = avatar
    }

    @Synchronized fun clear() { byKey.clear() }

    /** [channelUrl] must be a real uploader url (from StreamInfo), never a stamped placeholder. */
    suspend fun resolve(channelUrl: String): String? {
        get(null, channelUrl)?.let { return it }
        val a = UploaderAvatars.resolve(channelUrl)
        put(null, channelUrl, a)
        return a
    }
}
