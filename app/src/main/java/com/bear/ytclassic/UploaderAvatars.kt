package com.bear.ytclassic

import kotlinx.coroutines.CancellationException

/** Bounded in-memory cache: channel key -> avatar of that real uploader (fetched with [Repo.channel]). */
object UploaderAvatars {
    const val CAP = 200
    private val byKey = object : LinkedHashMap<String, String>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > CAP
    }

    @Synchronized fun get(channelUrl: String?): String? = ChannelOwner.key(channelUrl)?.let { byKey[it] }

    @Synchronized fun put(channelUrl: String?, avatar: String?) {
        val k = ChannelOwner.key(channelUrl) ?: return
        if (!avatar.isNullOrBlank()) byKey[k] = avatar
    }

    @Synchronized fun clear() = byKey.clear()

    suspend fun resolve(channelUrl: String): String? {
        get(channelUrl)?.let { return it }
        val a = try { Repo.channel(channelUrl).avatars.pick(88) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        put(channelUrl, a)
        return a
    }
}
