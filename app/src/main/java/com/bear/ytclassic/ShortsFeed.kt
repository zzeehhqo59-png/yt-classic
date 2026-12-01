package com.bear.ytclassic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.ArrayDeque
import java.util.Random

/**
 * Shorts tab feed. NewPipeExtractor 0.27.1 has no YouTube Shorts kiosk, so this
 * imitates a discover feed: related short-form items of current / watched /
 * liked / finished Shorts, chained endlessly; trending short-form and a
 * [ShortsDiscover.HASH_QUERY] / [ShortsLogic.FALLBACK_QUERY] search with paging
 * as fill; ChannelTabs.SHORTS from a few subscriptions as a small minority.
 * Already-watched (history) and already-shown (session) URLs are skipped,
 * plus HiddenRecs (ไม่สนใจ / ไม่ต้องแนะนำช่องนี้); pages are deduped;
 * [hasMore] stays true while related seeds or fill sources can still page.
 */
object ShortsFeed {
    @Volatile var lastFail: Throwable? = null
        internal set

    fun failMessage(): String? = lastFail?.let { Errors.list(it) }

    suspend fun create(extraSeeds: List<VideoItem> = emptyList()): Pager = withContext(Dispatchers.IO) {
        // Keep this cheap: extractor setup happens in the pager's background pumps
        // so next() can start waiting immediately.
        val seen = ShortsMixer.seenSet(ShortsSeen.snapshot(), emptyList())
        extraSeeds.forEach { if (it.url.isNotEmpty()) seen.add(it.url) }
        DiscoverShortsPager(RelatedShortsPager(emptyList(), seen), seen, Random(), extraSeeds)
    }

    /** Wraps any pager so only short-form clips are returned (search / mixed lists). */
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

    internal fun trendingPager(): Pager? {
        val kiosks = runCatching { ServiceList.YouTube.kioskList }.getOrNull() ?: return null
        val id = runCatching { kiosks.defaultKioskId }.getOrNull() ?: return null
        return runCatching {
            ListPager(kiosks.getExtractorById(id, null)) { items ->
                items.filterIsInstance<StreamInfoItem>().filter { it.isShort() }.map { it.toVideo() }
            }
        }.getOrNull()
    }

    internal fun historyUrls(): Set<String> =
        runCatching { History.recent(500).map { it.video.url }.toSet() }.getOrDefault(emptySet())
    fun startDiscoverRelated(pager: Pager) {
        (pager as? DiscoverShortsPager)?.startRelated()
    }

    fun releaseDiscover(pager: Pager?) {
        (pager as? DiscoverShortsPager)?.release()
    }
}

/**
 * Fetches [StreamInfo.relatedItems], keeps short-form only, and queues new URLs
 * so the chain can continue after the initial seeds.
 */
class RelatedShortsPager(
    seeds: Collection<String>,
    private val seen: Set<String>,
) : Pager {
    private val queue = ArrayDeque(seeds.filter { it.isNotEmpty() }.distinct())
    private val used = HashSet<String>()

    fun offerSeed(url: String) {
        if (url.isNotEmpty() && url !in used && url !in queue) queue.addLast(url)
    }

    override val hasMore get() = queue.isNotEmpty()

    override suspend fun next(): List<VideoItem> {
        val out = ArrayList<VideoItem>()
        var tries = 0
        while (out.size < ShortsDiscover.PAGE && queue.isNotEmpty() && tries < 3) {
            val url = queue.removeFirst()
            if (!used.add(url)) continue
            tries++
            val items = withTimeoutOrNull(8_000) {
                runCatching { Repo.stream(url).relatedItems }.getOrDefault(emptyList())
            } ?: emptyList<InfoItem>()
            val related = items.filterIsInstance<StreamInfoItem>().filter { it.isShort() }.map { it.toVideo() }
            for (v in ShortsLogic.dedupe(related)) {
                if (v.url.isEmpty() || v.url in seen) continue
                out.add(v)
                offerSeed(v.url)
            }
        }
        return ShortsLogic.dedupe(out)
    }
}

/** Fill first (timed), related in the background and drained when ready, plus a small subscription share. */
class DiscoverShortsPager(
    private val related: RelatedShortsPager,
    private val seen: MutableSet<String>,
    private val random: Random,
    private val extraSeeds: List<VideoItem> = emptyList(),
) : Pager {
    private val fill = java.util.concurrent.CopyOnWriteArrayList<Pager>()
    private val subs = java.util.concurrent.CopyOnWriteArrayList<Pager>()
    private val relatedBuf = ArrayDeque<VideoItem>()
    private val fillBuf = ArrayDeque<VideoItem>()
    private val subBuf = ArrayDeque<VideoItem>()
    private val bufLock = Any()
    private var relatedJob = SupervisorJob()
    private var relatedScope = CoroutineScope(relatedJob + Dispatchers.IO)
    private var relatedStarted = false
    private var sourcesDone = false
    private var pages = 0

    /** Start fill + related in the background; [next] returns as soon as fill (or ready related) can compose a page. */
    fun startRelated() {
        if (relatedJob.isCancelled) {
            relatedJob = SupervisorJob()
            relatedScope = CoroutineScope(relatedJob + Dispatchers.IO)
            relatedStarted = false
            sourcesDone = false
        }
        if (relatedStarted) return
        relatedStarted = true
        ShortsFeed.lastFail = null
        relatedScope.launch { startSources() }
    }

    private suspend fun startSources() {
        try {
        runCatching { ShortsFeed.historyUrls().forEach { seen.add(it) } }
        val seeds = ShortsDiscover.seedUrls(
            current = extraSeeds,
            finished = runCatching { History.finishedShorts() }.getOrDefault(emptyList()),
            liked = runCatching { Likes.liked().filter { it.isShortClip() } }.getOrDefault(emptyList()),
            watched = runCatching { History.recentShorts() }.getOrDefault(emptyList()),
        )
        seeds.forEach { related.offerSeed(it) }
        pump(relatedBuf) { if (related.hasMore) related.next() else emptyList() }
        ShortsFeed.trendingPager()?.let { p ->
            fill += p
            pump(fillBuf) { if (p.hasMore) p.next() else emptyList() }
        }
        for (q in listOf(ShortsDiscover.HASH_QUERY, ShortsLogic.FALLBACK_QUERY)) {
            val p = runCatching { ShortsFeed.onlyShorts(Repo.searchPager(q, ShortsDiscover.FILL_FILTER)) }.getOrNull() ?: continue
            fill += p
            pump(fillBuf) { if (p.hasMore) p.next() else emptyList() }
        }
        runCatching {
            for (ch in Subs.all().take(ShortsDiscover.SUB_SOURCE_CAP)) {
                val p = Repo.channelTab(ch.url, ChannelTabs.SHORTS)
                subs += p
                pump(subBuf) { if (p.hasMore) p.next() else emptyList() }
            }
        }
        } finally {
            sourcesDone = true
        }
    }

    private fun pump(buf: ArrayDeque<VideoItem>, fetch: suspend () -> List<VideoItem>) {
        relatedScope.launch {
            var emptyStreak = 0
            while (isActive && emptyStreak < ShortsLogic.SEARCH_ATTEMPTS) {
                val batch = try {
                    fetch()
                } catch (e: Throwable) {
                    ShortsFeed.lastFail = e
                    ShortsDbg.log("pump fail ${e.javaClass.simpleName}: ${e.message}")
                    emptyList()
                }
                if (batch.isEmpty()) {
                    emptyStreak++
                    continue
                }
                emptyStreak = 0
                synchronized(bufLock) { buf.addAll(batch) }
            }
        }
    }

    fun release() {
        relatedJob.cancel()
        synchronized(bufLock) {
            relatedBuf.clear()
            fillBuf.clear()
            subBuf.clear()
        }
    }

    private fun drain(buf: ArrayDeque<VideoItem>): List<VideoItem> = synchronized(bufLock) {
        buildList { while (buf.isNotEmpty()) add(buf.removeFirst()) }
    }

    private fun pending(buf: ArrayDeque<VideoItem>): Boolean = synchronized(bufLock) { buf.isNotEmpty() }

    private fun requeue(src: List<VideoItem>, buf: ArrayDeque<VideoItem>, used: Set<String>) {
        val left = src.filter { it.url.isNotEmpty() && it.url !in used }
        if (left.isEmpty()) return
        synchronized(bufLock) { left.asReversed().forEach { buf.addFirst(it) } }
    }


    override val hasMore get() =
        !sourcesDone || related.hasMore || pending(relatedBuf) || fill.any { it.hasMore } || pending(fillBuf) ||
            subs.any { it.hasMore } || pending(subBuf)

    override suspend fun next(): List<VideoItem> {
        startRelated()
        val waitMs = if (pages == 0) ShortsDiscover.FIRST_WAIT_MS else ShortsDiscover.FILL_TIMEOUT_MS
        val deadline = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < deadline) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining > 0 && !pending(fillBuf) && !pending(relatedBuf) && (pages == 0 || !pending(subBuf))) {
                // Wait for any background source; do not join hung fetches.
                withTimeoutOrNull(minOf(remaining, 400)) {
                    while (!pending(fillBuf) && !pending(relatedBuf) && (pages == 0 || !pending(subBuf)) && isActive) {
                        delay(50)
                    }
                }
            }
            val fillItems = drain(fillBuf)
            val rel = drain(relatedBuf)
            val subItems = drain(subBuf)
            val hidden = hiddenLists()
            var mixed = ShortsDiscover.compose(rel, fillItems, subItems, seen, hidden.first, hidden.second, random)
            if (mixed.isEmpty() && pages == 0 && (fillItems.isNotEmpty() || rel.isNotEmpty())) {
                // First page last resort: allow already-watched clips (still skip hidden) so swipe works.
                mixed = ShortsDiscover.compose(rel, fillItems, subItems, emptySet(), hidden.first, hidden.second, random)
            }
            mixed.forEach {
                seen.add(it.url)
                ShortsSeen.mark(it.url)
                related.offerSeed(it.url)
            }
            val used = mixed.map { it.url }.toSet()
            requeue(fillItems, fillBuf, used)
            requeue(rel, relatedBuf, used)
            requeue(subItems, subBuf, used)
            if (mixed.isNotEmpty()) {
                pages++
                return mixed
            }
            if (System.currentTimeMillis() >= deadline) break
            delay(ShortsDiscover.RELATED_WAIT_MS)
        }
        return emptyList()
    }
}

private fun hiddenLists(): Pair<Set<String>, Set<String>> {
    val snap = runCatching { HiddenRecs.snapshot() }.getOrNull() ?: return emptySet<String>() to emptySet()
    return snap.videos.keys to snap.channels
}
