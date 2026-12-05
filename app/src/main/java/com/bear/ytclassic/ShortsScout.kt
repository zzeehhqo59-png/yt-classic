package com.bear.ytclassic

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shorts channel rotation (6.3.6b): every subscription's uploads feed is read ahead (cached 15 min by
 * [ChannelDates]) so channels open newest-upload first instead of alphabetically, and a channel that
 * already had a turn waits behind the ones that did not. @handle subscriptions are resolved to their
 * /channel/UC… url once ([Subs.canonicalize]) so they get dates too.
 */
internal class ShortsScout(private val scope: CoroutineScope) {
    private val newest = ConcurrentHashMap<String, Long>()
    private val feedUrl = ConcurrentHashMap<String, String>()
    private val turns = ConcurrentHashMap<String, Int>()
    private val known = AtomicInteger()

    fun start(channels: List<Channel>) {
        val gate = Semaphore(ShortsDiscover.SCOUT_PARALLEL)
        for (ch in channels) scope.launch { gate.withPermit { look(ch.url) } }
    }

    private suspend fun look(url: String) {
        val o = ChannelDates.forChannel(feedFor(url))
        newest[url] = o.dates.values.maxOrNull() ?: 0L
        known.incrementAndGet()
    }

    /** The url to read [url]'s uploads feed with (a resolved UC url for @handle subscriptions). */
    suspend fun feedFor(url: String): String {
        if (ChannelDates.channelId(url) != null) return url
        feedUrl[url]?.let { return it }
        val uc = withContext(Dispatchers.IO) { Subs.canonicalize(url) } ?: url
        feedUrl[url] = uc
        return uc
    }

    /** The first opening waits a moment so the freshest channels known by then open first. */
    suspend fun awaitFirst(total: Int) {
        val want = minOf(total, ShortsDiscover.OPEN_MAX * 3)
        withTimeoutOrNull(ShortsDiscover.SCOUT_WAIT_MS) { while (known.get() < want) delay(100) }
    }

    /** Takes the queued channel with the fewest turns, newest upload first among those. */
    fun pollBest(queue: ConcurrentLinkedDeque<Channel>): Channel? {
        val list = queue.toList()
        if (list.isEmpty()) return null
        val i = ShortsDiscover.pickNext(list.map { newest[it.url] }, list.map { turns[it.url] ?: 0 })
        val ch = list[i]
        if (!queue.remove(ch)) return queue.pollFirst()
        turns[ch.url] = (turns[ch.url] ?: 0) + 1
        return ch
    }
}
