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
 * Shorts tab feed (6.3.3): ONLY [ChannelTabs.SHORTS] of subscribed channels, every
 * channel's first page fetched through the hardened [ShortsTabPager]; clips merged
 * newest first across channels. No search,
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

    /** Fresher clips for the controller to insert ahead of the queue (empty for other pagers). */
    fun takeNewer(pager: Pager?, thresholdMs: Long): List<VideoItem> =
        (pager as? DiscoverShortsPager)?.takeNewer(thresholdMs).orEmpty()

    fun settling(pager: Pager?): Boolean = (pager as? DiscoverShortsPager)?.settling == true

    fun startDiscoverRelated(pager: Pager) {
        (pager as? DiscoverShortsPager)?.startRelated()
    }

    fun releaseDiscover(pager: Pager?) {
        (pager as? DiscoverShortsPager)?.release()
    }
}

/**
 * One buffer per subscribed channel. Every channel's first Shorts-tab page is fetched in the
 * background (and its newest clips dated, see [ShortsDates]); [next] returns the globally newest
 * clips as soon as the first batch is ready, [takeNewer] hands out clips newer than a given time
 * so the controller can insert them ahead of what is queued. Create stays cheap.
 */
class DiscoverShortsPager(private val seen: MutableSet<String>) : Pager {
    private class Src(val pager: Pager) {
        val buf = ArrayList<VideoItem>()
        @Volatile var fetching = false
        /** First page fetched (or failed) and dated. */
        @Volatile var done = false
    }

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
    private var lastKey: String? = null

    /** Channels are still being fetched / dated: fresher clips may still turn up. */
    val settling: Boolean get() = !sourcesDone || open.any { !it.done }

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
                for (ch in subs) runCatching {
                    open += Src(ShortsTabPager(Repo.channelTab(ch.url, ChannelTabs.SHORTS), ch.url, ch.name))
                }.onFailure { ShortsFeed.lastFail = it }
                refill()
            } finally {
                sourcesDone = true
            }
        }
    }

    private fun buffered(): Int = synchronized(bufLock) { open.sumOf { it.buf.size } }

    /** Fetches every channel's first page, and the next page of channels running low. */
    private fun refill() {
        for (s in open) {
            val low = synchronized(bufLock) { s.buf.size < ShortsDiscover.CHANNEL_LOW }
            if (s.fetching || !s.pager.hasMore || (s.done && !low)) continue
            s.fetching = true
            scope.launch {
                try {
                    gate.withPermit {
                        val batch = s.pager.next().filter { ShortsDiscover.keep(it) }
                        val fresh = synchronized(bufLock) {
                            val have = s.buf.map { ShortsLogic.clipId(it.url) }.toSet()
                            batch.filter { ShortsLogic.clipId(it.url) !in have }
                        }
                        synchronized(bufLock) { s.buf.addAll(fresh) }
                        if (!s.done) {
                            // date the newest clips so channels can be merged newest first
                            val dated = ShortsDates.date(fresh.take(ShortsDates.MAX_PER_CHANNEL))
                            synchronized(bufLock) {
                                dated.forEach { d ->
                                    val i = s.buf.indexOfFirst { it.url == d.url }
                                    if (i >= 0) s.buf[i] = d
                                }
                            }
                        }
                    }
                } catch (e: Throwable) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    ShortsFeed.lastFail = e
                    ShortsDbg.log("tab fail ${e.javaClass.simpleName}: ${e.message}")
                } finally {
                    s.done = true
                    s.fetching = false
                }
            }
        }
    }

    fun release() {
        job.cancel()
        synchronized(bufLock) { open.forEach { it.buf.clear() } }
    }

    private fun pending(): Boolean = buffered() > 0

    private fun firstBatchDone(): Boolean = open.take(ShortsDiscover.OPEN_BATCH).all { it.done }

    override val hasMore get() =
        !sourcesDone || pending() || open.any { !it.done || it.fetching || it.pager.hasMore }

    /** Takes a page from the buffers (newest first); [newerThan] limits it to clips fresher than that. */
    private fun take(before: String?, newerThan: Long?): ShortsDiscover.Pick {
        val hidden = hiddenLists()
        return synchronized(bufLock) {
            val srcs = open.toList()
            val p = ShortsDiscover.newestFirst(
                srcs.map { it.buf.toList() }, seen, hidden.first, hidden.second, before = before, newerThan = newerThan,
            )
            srcs.forEachIndexed { i, s -> repeat(minOf(p.consumed[i], s.buf.size)) { s.buf.removeAt(0) } }
            p
        }
    }

    /** Clips newer than [thresholdMs] (dated only), newest first, to insert ahead of the queue. */
    fun takeNewer(thresholdMs: Long): List<VideoItem> {
        val pick = take(null, thresholdMs)
        pick.items.forEach { seen.add(ShortsLogic.clipId(it.url)) }
        return pick.items
    }

    // IO: opening a channel tab and the merge must stay off the main thread
    override suspend fun next(): List<VideoItem> = withContext(Dispatchers.IO) { nextPage() }

    private suspend fun nextPage(): List<VideoItem> {
        startRelated()
        val start = System.currentTimeMillis()
        val deadline = start + if (pages == 0) ShortsDiscover.FIRST_WAIT_MS else ShortsDiscover.FILL_TIMEOUT_MS
        var firstClipAt = 0L
        while (true) {
            refill()
            val now = System.currentTimeMillis()
            if (pending() && firstClipAt == 0L) firstClipAt = now
            val remaining = deadline - now
            if (remaining > 0 && !pending()) {
                withTimeoutOrNull(minOf(remaining, 400)) { while (!pending() && isActive) delay(50) }
            }
            // page 0: wait for the first batch (dated) but not long after the first clip is ready
            val ready = pages > 0 || firstBatchDone() || (firstClipAt > 0 && now - firstClipAt >= ShortsDiscover.FIRST_GRACE_MS)
            if (ready || now >= deadline) {
                val pick = take(lastKey, null)
                pick.items.forEach { seen.add(ShortsLogic.clipId(it.url)) }
                if (pick.items.isNotEmpty()) {
                    pages++
                    lastKey = ShortsSpread.key(pick.items.last())
                    logPage(pick)
                    refill()
                    return pick.items
                }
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
        val dated = pick.items.count { it.uploadedMs > 0 }
        runCatching { ProblemLog.info(pick.summary(pages) + " · รู้เวลาอัปโหลด $dated") }
    }
}

private fun hiddenLists(): Pair<Set<String>, Set<String>> {
    val snap = runCatching { HiddenRecs.snapshot() }.getOrNull() ?: return emptySet<String>() to emptySet()
    return snap.videos.keys to snap.channels
}
