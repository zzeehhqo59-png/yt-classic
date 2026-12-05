package com.bear.ytclassic

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable
import java.util.concurrent.atomic.AtomicInteger

/**
 * Subscriptions feed: latest videos (Videos tab, so no Shorts) of every subscribed channel, newest first.
 * 6.3.7: plus streams live right now (Live tab; the Videos tab does not list them), pinned on top ([SubsFeedOrder]).
 */
object Feed {
    private class Cache(val time: Long, val urls: Set<String>, val items: ArrayList<VideoItem>) : Serializable
    const val MAX_AGE_MS = 30 * 60 * 1000L
    private const val PER_CHANNEL = 10
    private const val PARALLEL = 6
    private const val LIVE_PER_CHANNEL = 3
    /** Other uploaders (collabs) whose avatar is fetched per refresh; the rest show no avatar. */
    const val MAX_RESOLVE = 30

    /** v2 (6.0.30): v1 caches carried the subscribed channel's avatar on other uploaders' videos. */
    private fun file(c: Context) = File(c.filesDir, "feed.v2.cache")
    private fun dropOld(c: Context) { runCatching { File(c.filesDir, "feed.cache").delete() } }

    /** Cached feed if it was built for the current subscription list. Returns (items, ageMs). */
    suspend fun cached(c: Context): Pair<List<VideoItem>, Long>? = withContext(Dispatchers.IO) {
        dropOld(c)
        runCatching {
            val cache = ObjectInputStream(file(c).inputStream().buffered()).use { it.readObject() as Cache }
            val urls = Subs.all().map { it.url }.toSet()
            if (cache.urls != urls) null else cache.items to (System.currentTimeMillis() - cache.time)
        }.getOrNull()
    }

    suspend fun refresh(c: Context, progress: (done: Int, total: Int) -> Unit): List<VideoItem> = coroutineScope {
        val subs = Subs.all()
        val sem = Semaphore(PARALLEL)
        val done = AtomicInteger()
        val lists = subs.map { ch ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    val vids = runCatching { Repo.channelVideos(ch.url).next().take(PER_CHANNEL) }.getOrDefault(emptyList())
                    val lives = runCatching {
                        Repo.channelTab(ch.url, org.schabi.newpipe.extractor.channel.tabs.ChannelTabs.LIVESTREAMS).next().filter { it.live }.take(LIVE_PER_CHANNEL)
                    }.getOrDefault(emptyList())
                    var avatar = ch.avatar
                    if (avatar == null) runCatching {
                        val info = Repo.channel(ch.url)
                        avatar = info.avatars.pick(88)
                        Subs.update(Channel(ch.url, info.name.ifBlank { ch.name }, avatar, info.subscriberCount))
                    }
                    progress(done.incrementAndGet(), subs.size)
                    (lives + vids).map { v -> ChannelOwner.fillFromSource(v, ch.url, ch.name, avatar) }
                }
            }
        }.awaitAll()
        val sorted = SubsFeedOrder.sort(lists.flatten().distinctBy { it.url }).take(300)
        val items = ArrayList(withRealAvatars(sorted, subs))
        withContext(Dispatchers.IO) {
            runCatching {
                ObjectOutputStream(file(c).outputStream().buffered()).use {
                    it.writeObject(Cache(System.currentTimeMillis(), subs.map { s -> s.url }.toSet(), items))
                }
            }
        }
        items
    }

    /** Videos of another uploader get that uploader's avatar: from a subscription, the cache, or [Repo.channel]. */
    private suspend fun withRealAvatars(items: List<VideoItem>, subs: List<Channel>): List<VideoItem> = coroutineScope {
        val subAvatar = subs.mapNotNull { s -> ChannelOwner.key(s.url)?.let { k -> s.avatar?.let { k to it } } }.toMap()
        val missing = items.filter { it.avatar.isNullOrBlank() && !it.channelUrl.isNullOrBlank() }
            .mapNotNull { it.channelUrl }.distinctBy { ChannelOwner.key(it) }
            .filter { ChannelOwner.key(it) !in subAvatar && UploaderAvatars.get(it) == null }
            .take(MAX_RESOLVE)
        val sem = Semaphore(PARALLEL)
        missing.map { u -> async(Dispatchers.IO) { sem.withPermit { UploaderAvatars.resolve(u) } } }.awaitAll()
        items.map { v ->
            if (!v.avatar.isNullOrBlank() || v.channelUrl.isNullOrBlank()) v
            else v.copy(avatar = subAvatar[ChannelOwner.key(v.channelUrl)] ?: UploaderAvatars.get(v.channelUrl))
        }
    }
}
