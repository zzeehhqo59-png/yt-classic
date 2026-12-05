package com.bear.ytclassic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs

/**
 * Shorts tab feed (6.3.2): ONLY [ChannelTabs.SHORTS] of subscribed channels,
 * opened progressively (all subscriptions, [ShortsDiscover.OPEN_BATCH] at a time)
 * through the hardened [ShortsTabPager]; round-robin across channels. No search,
 * no kiosk, no related. NewPipeExtractor 0.27.1 has no YouTube Shorts kiosk.
 * Already-shown (persisted videoId), watched and hidden clips are skipped.
 */
object ShortsFeed {
    @Volatile var lastFail: Throwable? = null
        internal set

    fun failMessage(): String? = lastFail?.let { Errors.list(it) }

    suspend fun create(extraSeeds: List<VideoItem> = emptyList()): Pager = withContext(Dispatchers.IO) {
        val seen = ShortsMixer.seenSet(ShortsSeen.snapshot(), historyIds())
        extraSeeds.forEach { if (it.url.isNotEmpty()) seen.add(ShortsLogic.clipId(it.url)) }
        DiscoverShortsPager(seen)
    }

    /** Wraps any pager so only short-form clips are returned (mixed lists). */
    fun onlyShorts(inner: Pager): Pager = object : Pager {
        override val hasMore get() = inner.hasMore
        override suspend fun next(): List<VideoItem> {
            val out = ArrayList<VideoItem>()
            var tries = 0
            while (out.isEmpty() && inner.hasMore && tries < ShortsLogic.SEARCH_ATTEMPTS) {
                out += inner.next().filter { it.isShortClip() }
                tries++
            }
            return ShortsLogic.dedupe(out)
        }
    }

    internal fun historyIds(): Set<String> =
        runCatching {
            History.recentShorts(500).map { ShortsLogic.clipId(it.url) }.filter { it.isNotEmpty() }.toSet()
        }.getOrDefault(emptySet())

    /** End page mode for the feed pager (null when the pager is not the subscriptions feed). */
    fun endMode(pager: Pager?): ShortsAhead.End? = (pager as? DiscoverShortsPager)?.let {
        ShortsAhead.endMode(it.hasSubs, !it.hasMore)
    }

    fun startDiscoverRelated(pager: Pager) {
        (pager as? DiscoverShortsPager)?.startRelated()
    }

    fun releaseDiscover(pager: Pager?) {
        (pager as? DiscoverShortsPager)?.release()
    }
}

/**
 * One buffer per subscribed channel, filled from its Shorts tab in the background; [next]
 * returns as soon as one clip can be shown. Create stays cheap.
 */
class DiscoverShortsPager(private val seen: MutableSet<String>) : Pager {
    private class Src(val pager: Pager) {
        val buf = ArrayList<VideoItem>()
        @Volatile var fetching = false
    }

    private val queue = java.util.concurrent.ConcurrentLinkedDeque<Channel>()
    private val open = java.util.concurrent.CopyOnWriteArrayList<Src>()
    private val bufLock = Any()
    private val gate = Semaphore(ShortsDiscover.PARALLEL)
    private var job = SupervisorJob()
    private var scope = CoroutineScope(job + Dispatchers.IO)
    private var started = false
    @Volatile private var sourcesDone = false
    /** null until the subscription list is read. */
    @Volatile var hasSubs: Boolean? = null
        private set
    private var pages = 0
    private var logged = 0

    fun startRelated() {
        if (job.isCancelled) {
            job = SupervisorJob()
            scope = CoroutineScope(job + Dispatchers.IO)
            started = false
        }
        if (started) return
        started = true
        ShortsFeed.lastFail = null
        scope.launch {
            try {
                val subs = runCatching { Subs.all() }.getOrDefault(emptyList())
                hasSubs = subs.isNotEmpty()
                queue.addAll(subs)
                openMore()
            } finally {
                sourcesDone = true
            }
        }
    }

    /** Opens the next [ShortsDiscover.OPEN_BATCH] subscriptions' Shorts tabs. */
    private fun openMore() {
        repeat(ShortsDiscover.OPEN_BATCH) {
            val ch = queue.pollFirst() ?: return
            runCatching {
                open += Src(ShortsTabPager(Repo.channelTab(ch.url, ChannelTabs.SHORTS), ch.url, ch.name))
            }.onFailure { ShortsFeed.lastFail = it }
        }
        refill()
    }

    private fun buffered(): Int = synchronized(bufLock) { open.sumOf { it.buf.size } }

    /** Fetches the next page of channels running low; opens more channels when everything is low. */
    private fun refill() {
        for (s in open) {
            val low = synchronized(bufLock) { s.buf.size < ShortsDiscover.CHANNEL_LOW }
            if (!low || s.fetching || !s.pager.hasMore) continue
            s.fetching = true
            scope.launch {
                try {
                    val batch = gate.withPermit { s.pager.next() }.filter { ShortsDiscover.keep(it) }
                    synchronized(bufLock) { s.buf.addAll(batch) }
                } catch (e: Throwable) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    ShortsFeed.lastFail = e
                    ShortsDbg.log("tab fail ${e.javaClass.simpleName}: ${e.message}")
                } finally {
                    s.fetching = false
                }
            }
        }
        if (queue.isNotEmpty() && buffered() < ShortsDiscover.PAGE * 2 && open.none { it.fetching }) openMore()
    }

    fun release() {
        job.cancel()
        synchronized(bufLock) { open.forEach { it.buf.clear() } }
    }

    private fun pending(): Boolean = buffered() > 0

    override val hasMore get() =
        !sourcesDone || queue.isNotEmpty() || pending() || open.any { it.fetching || it.pager.hasMore }

    // IO: opening a channel tab and the round-robin must stay off the main thread
    override suspend fun next(): List<VideoItem> = withContext(Dispatchers.IO) { nextPage() }

    private suspend fun nextPage(): List<VideoItem> {
        startRelated()
        val waitMs = if (pages == 0) ShortsDiscover.FIRST_WAIT_MS else ShortsDiscover.FILL_TIMEOUT_MS
        val deadline = System.currentTimeMillis() + waitMs
        while (true) {
            refill()
            val remaining = deadline - System.currentTimeMillis()
            if (remaining > 0 && !pending()) {
                withTimeoutOrNull(minOf(remaining, 400)) { while (!pending() && isActive) delay(50) }
            }
            val hidden = hiddenLists()
            val pick = synchronized(bufLock) {
                val srcs = open.toList()
                val p = ShortsDiscover.roundRobin(srcs.map { it.buf.toList() }, seen, hidden.first, hidden.second)
                srcs.forEachIndexed { i, s -> repeat(minOf(p.consumed[i], s.buf.size)) { s.buf.removeAt(0) } }
                p
            }
            pick.items.forEach { seen.add(ShortsLogic.clipId(it.url)) }
            if (pick.items.isNotEmpty()) {
                pages++
                logPage(pick)
                refill()
                return pick.items
            }
            if (System.currentTimeMillis() >= deadline || !hasMore) break
            delay(ShortsDiscover.POLL_MS)
        }
        return emptyList()
    }

    /** Info line in บันทึกปัญหา for the first pages only (not spammy). */
    private fun logPage(pick: ShortsDiscover.Pick) {
        if (logged >= 3) return
        logged++
        runCatching { ProblemLog.info(pick.summary(pages)) }
    }
}

private fun hiddenLists(): Pair<Set<String>, Set<String>> {
    val snap = runCatching { HiddenRecs.snapshot() }.getOrNull() ?: return emptySet<String>() to emptySet()
    return snap.videos.keys to snap.channels
}
