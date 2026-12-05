package com.bear.ytclassic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.async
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

    fun applyCachedDates(pager: Pager?): Map<String, Long> =
        (pager as? DiscoverShortsPager)?.applyCachedDates() ?: ChannelDates.allCached()

    fun settling(pager: Pager?): Boolean = (pager as? DiscoverShortsPager)?.settling == true

    fun startDiscoverRelated(pager: Pager) {
        (pager as? DiscoverShortsPager)?.startRelated()
    }

    fun releaseDiscover(pager: Pager?) {
        (pager as? DiscoverShortsPager)?.release()
    }
}

/**
 * One buffer per subscribed channel, at most [ShortsDiscover.OPEN_MAX] Shorts tabs open at a time
 * (a drained tab is closed and the next channel opens). Each opened channel's first page is dated
 * from its uploads feed ([ChannelDates]); [next] returns the newest clips of the open channels,
 * [takeNewer] hands out clips newer than a given time so the controller can insert them ahead.
 */
class DiscoverShortsPager(private val seen: MutableSet<String>) : Pager {
    private class Src(val pager: Pager, val ch: Channel) {
        val channelUrl get() = ch.url
        val buf = ArrayList<VideoItem>()
        /** Clips of this channel handed out this turn ([ShortsDiscover.CHANNEL_CAP]); undated clips estimated so far. */
        @Volatile var taken = 0
        @Volatile var ranked = 0
        @Volatile var fetching = false
        /** First page fetched (or failed) and dated. */
        @Volatile var done = false
        /** Undated clips kept so far when this is an official news channel (6.3.8). */
        @Volatile var newsUndated = 0
    }

    private val queue = java.util.concurrent.ConcurrentLinkedDeque<Channel>()
    /** At most [ShortsDiscover.OPEN_MAX] tabs; a drained one is retired (released) so the next channel can open. */
    private val open = java.util.concurrent.CopyOnWriteArrayList<Src>()
    private var opened = 0
    private val bufLock = Any()
    /** retire + open as ONE step (6.3.6b): two callers at once opened 2 x OPEN_MAX tabs. */
    private val slotLock = Any()
    /** No tab opens until the scout had its moment to rank channels. */
    @Volatile private var openReady = false
    private val gate = Semaphore(ShortsDiscover.PARALLEL)
    private var job = SupervisorJob()
    private var scope = CoroutineScope(job + Dispatchers.IO)
    private var scout = ShortsScout(scope)
    private var started = false
    @Volatile private var sourcesDone = false
    /** null until the subscription list is read. */
    @Volatile var hasSubs: Boolean? = null
        private set
    private var pages = 0
    private var logged = 0
    private var lastKey: String? = null
    private val feedLock = Any()
    private val feedCounted = HashSet<String>()
    private var feedSuccess = 0
    private val feedReasons = LinkedHashMap<String, Int>()
    private var feedEntries = 0
    private var feedMatched = 0
    @Volatile private var feedLogged = false

    /** Channels are still being fetched / dated: fresher clips may still turn up. */
    val settling: Boolean get() = !sourcesDone || queue.isNotEmpty() || open.any { !it.done }

    fun startRelated() {
        if (job.isCancelled) {
            job = SupervisorJob()
            scope = CoroutineScope(job + Dispatchers.IO)
            scout = ShortsScout(scope)
            openReady = false
            started = false
        }
        if (started) return
        started = true
        ShortsFeed.lastFail = null
        scope.launch {
            try {
                val subs = runCatching { Subs.all() }.getOrDefault(emptyList())
                hasSubs = subs.isNotEmpty()
                scout.start(subs)
                queue.addAll(subs)
                scout.awaitFirst(subs.size)
                openReady = true
                refill()
            } finally {
                sourcesDone = true
            }
        }
    }

    private fun buffered(): Int = synchronized(bufLock) { open.sumOf { it.buf.size } }

    /** Opens queued channels while fewer than [ShortsDiscover.OPEN_MAX] tabs are open. */
    private fun openMore() {
        if (!openReady) return
        repeat(ShortsDiscover.toOpen(open.size, queue.size)) {
            val ch = scout.pollBest(queue) ?: return
            runCatching {
                open += Src(ShortsTabPager(Repo.channelTab(ch.url, ChannelTabs.SHORTS), ch.url, ch.name), ch)
                opened++
            }.onFailure { ShortsFeed.lastFail = it }
        }
    }

    /**
     * While other channels wait, a tab is closed when its buffer is drained, or when it reached
     * [ShortsDiscover.CHANNEL_CAP] clips this turn (then it queues again, behind channels with no turn yet).
     */
    private fun retire() {
        if (queue.isEmpty()) return
        synchronized(bufLock) {
            for (s in open) {
                if (!s.done || s.fetching) continue
                val capped = s.taken >= ShortsDiscover.CHANNEL_CAP
                if (s.buf.isEmpty() || capped) open.remove(s)
                if (capped && (s.buf.isNotEmpty() || s.pager.hasMore)) queue.addLast(s.ch)
            }
        }
    }

    /** Fetches every open channel's first page, and the next page of channels running low. */
    private fun refill() {
        synchronized(slotLock) { retire(); openMore() }
        for (s in open) {
            val low = synchronized(bufLock) { s.buf.size < ShortsDiscover.CHANNEL_LOW }
            if (s.fetching || !s.pager.hasMore || (s.done && (!low || queue.isNotEmpty()))) continue
            s.fetching = true
            scope.launch {
                try {
                    gate.withPermit {
                        // page + channel uploads feed (for dates) together; later pages hit the feed cache
                        val (raw, outcome) = kotlinx.coroutines.coroutineScope<Pair<List<VideoItem>, ChannelDates.Outcome>> {
                            val d = async { ChannelDates.forChannel(scout.feedFor(s.channelUrl)) }
                            val page = s.pager.next().filter { ShortsDiscover.keep(it) }
                            page to d.await()
                        }
                        val dated = ChannelDates.apply(raw, outcome.dates)
                        if (!s.done) noteFeed(s.channelUrl, outcome, dated.count { it.uploadedMs > 0 })
                        val newsCh = NewsPrefs.shorts && NewsChannels.isOfficial(s.channelUrl)
                        val (kept, undated) = News.shortsKeep(newsCh, dated, System.currentTimeMillis(), s.newsUndated)
                        s.newsUndated = undated
                        val batch = ShortsDiscover.estimate(kept, outcome.dates, s.ranked)
                        s.ranked += batch.size
                        synchronized(bufLock) {
                            val have = s.buf.map { ShortsLogic.clipId(it.url) }.toSet()
                            s.buf.addAll(batch.filter { ShortsLogic.clipId(it.url) !in have })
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
        queue.clear()
        synchronized(bufLock) { open.forEach { it.buf.clear() }; open.clear() }
    }

    private fun pending(): Boolean = buffered() > 0

    private fun withClips(): Int = synchronized(bufLock) { open.count { it.buf.isNotEmpty() } }

    private fun firstBatchDone(): Boolean = open.take(ShortsDiscover.OPEN_BATCH).all { it.done }

    override val hasMore get() =
        !sourcesDone || queue.isNotEmpty() || pending() || open.any { !it.done || it.fetching || it.pager.hasMore }

    /** Takes a page from the buffers (newest first); [newerThan] limits it to clips fresher than that. */
    private fun take(before: String?, newerThan: Long?): ShortsDiscover.Pick {
        val hidden = hiddenLists()
        return synchronized(bufLock) {
            val srcs = open.toList()
            val p = ShortsDiscover.newestFirst(
                srcs.map { it.buf.toList() }, seen, hidden.first, hidden.second, before = before, newerThan = newerThan,
            )
            srcs.forEachIndexed { i, s ->
                repeat(minOf(p.consumed[i], s.buf.size)) { s.buf.removeAt(0) }
                s.taken += p.picked[i]
            }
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
            // page 0: wait for a mix (several channels or many clips; clips arrive already dated), at most FIRST_MAX_WAIT_MS
            val waited = if (firstClipAt == 0L) 0L else now - firstClipAt
            val ready = pages > 0 || ShortsDiscover.firstPageEnough(withClips(), buffered(), firstBatchDone(), waited)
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
        val (entries, matched) = synchronized(feedLock) { feedEntries to feedMatched }
        runCatching {
            ProblemLog.info(
                pick.summary(pages) + " · รู้เวลาอัปโหลด $dated · ช่องที่เปิด ${open.size} (เปิดแล้ว $opened, รอ ${queue.size})" +
                    " · ฟีด $entries รายการ ตรงกับคลิป $matched",
            )
        }
        logFeed()
    }

    /** Apply any RSS dates that arrived after clips were buffered (does not fetch). */
    fun applyCachedDates(): Map<String, Long> {
        val all = ChannelDates.allCached()
        if (all.isNotEmpty()) synchronized(bufLock) {
            for (s in open) {
                val dated = ChannelDates.apply(s.buf, all)
                if (dated !== s.buf) { s.buf.clear(); s.buf.addAll(dated) }
            }
        }
        logFeed()
        return all
    }

    private fun noteFeed(channelUrl: String, o: ChannelDates.Outcome, matched: Int) {
        val key = ChannelDates.channelId(channelUrl) ?: channelUrl
        synchronized(feedLock) {
            if (!feedCounted.add(key)) return
            feedEntries += o.dates.size
            feedMatched += matched
            val kind = ChannelDates.kind(o, matched)
            if (kind == null) feedSuccess++ else feedReasons[kind] = (feedReasons[kind] ?: 0) + 1
        }
    }

    /** The feed stats line, ONCE per session, when every opened channel is done (6.3.6b: no log flooding). */
    private fun logFeed() {
        if (feedLogged || open.isEmpty() || open.any { !it.done }) return
        val (ok, reasons) = synchronized(feedLock) { feedSuccess to LinkedHashMap(feedReasons) }
        if (ok == 0 && reasons.isEmpty()) return
        feedLogged = true
        runCatching { ProblemLog.info(ChannelDates.formatStats(ok, reasons)) }
    }
}

private fun hiddenLists(): Pair<Set<String>, Set<String>> {
    val snap = runCatching { HiddenRecs.snapshot() }.getOrNull() ?: return emptySet<String>() to emptySet()
    return snap.videos.keys to snap.channels
}
