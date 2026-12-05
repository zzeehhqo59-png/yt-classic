package com.bear.ytclassic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.ArrayDeque
import java.util.Random

/**
 * Shorts tab feed. Uses only YouTube-marked short-form items already identified
 * by NewPipeExtractor 0.27.1: [StreamInfoItem.isShortFormContent], `/shorts/`
 * URLs, reel and lockup list items (surfaced as [StreamInfoItem]), related
 * short-form of current / watched / finished / liked clips and normal
 * videos, a 2nd hop through unknown channels, interest searches built from
 * his titles ("<topic> #shorts", short-form results only) and
 * [ChannelTabs.SHORTS] of his own channels (capped 25%). No default-kiosk
 * (LIVE) trending fill.
 * Already-shown (persisted videoId) and hidden recommendations are skipped.
 * NewPipeExtractor 0.27.1 has no YouTube Shorts kiosk. Localization is the
 * app-wide `th`/`TH` NewPipe init; no extra APIs.
 */
object ShortsFeed {
    @Volatile var lastFail: Throwable? = null
        internal set

    fun failMessage(): String? = lastFail?.let { Errors.list(it) }

    suspend fun create(extraSeeds: List<VideoItem> = emptyList()): Pager = withContext(Dispatchers.IO) {
        val seen = ShortsMixer.seenSet(ShortsSeen.snapshot(), historyIds())
        extraSeeds.forEach { if (it.url.isNotEmpty()) seen.add(ShortsLogic.clipId(it.url)) }
        val ownKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val isOwn: (VideoItem) -> Boolean = { v -> ShortsSpread.key(v)?.let { it in ownKeys } == true }
        DiscoverShortsPager(RelatedShortsPager(emptyList(), seen, isOwn), seen, Random(), extraSeeds, ownKeys)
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

    internal fun watchedChannelUrls(cap: Int = ShortsDiscover.CHANNEL_SOURCE_CAP): List<String> {
        val out = LinkedHashSet<String>()
        val shorts = runCatching { History.recentShorts(80) }.getOrDefault(emptyList())
        val recent = runCatching { History.recent(200).map { it.video } }.getOrDefault(emptyList())
        for (v in shorts + recent) {
            val u = v.channelUrl?.takeIf { it.isNotEmpty() } ?: continue
            out.add(u)
            if (out.size >= cap) break
        }
        return out.toList()
    }

    fun startDiscoverRelated(pager: Pager) {
        (pager as? DiscoverShortsPager)?.startRelated()
    }

    fun releaseDiscover(pager: Pager?) {
        (pager as? DiscoverShortsPager)?.release()
    }
}

/**
 * Fetches [StreamInfo] related items (via the shared [ShortsStreamCache]) of
 * seed videos (his Shorts and normal videos), keeps short-form only, and
 * chains a 2nd hop only through clips of channels he does not already watch.
 */
class RelatedShortsPager(
    seeds: Collection<String>,
    private val seen: Set<String>,
    private val isOwn: (VideoItem) -> Boolean = { false },
) : Pager {
    private val queue = ArrayDeque(seeds.filter { it.isNotEmpty() }.distinct())
    private val used = HashSet<String>()
    private val derived = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** Clip ids found through a 2nd-hop seed (for the per-page source counts). */
    val hop2Ids: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun offerSeed(url: String) {
        if (url.isNotEmpty() && url !in used && url !in queue) queue.addLast(url)
    }

    /** 2nd hop: continue only from clips of unknown channels. */
    fun offerDerived(v: VideoItem) {
        if (v.url.isEmpty() || isOwn(v)) return
        derived.add(v.url)
        offerSeed(v.url)
    }

    override val hasMore get() = queue.isNotEmpty()

    override suspend fun next(): List<VideoItem> {
        val out = ArrayList<VideoItem>()
        var tries = 0
        while (out.size < ShortsDiscover.PAGE && queue.isNotEmpty() && tries < 4) {
            val url = queue.removeFirst()
            if (!used.add(url)) continue
            tries++
            val hop2 = url in derived
            val items = withTimeoutOrNull(8_000) {
                runCatching { ShortsStreamCache.getOrFetch(url).relatedItems }
                    .onFailure {
                        ShortsFeed.lastFail = it
                        ShortsDbg.log("related fail ${it.javaClass.simpleName}: ${it.message}")
                    }
                    .getOrDefault(emptyList())
            } ?: emptyList()
            val related = items.filterIsInstance<StreamInfoItem>().filter { it.isShort() }.map { it.toVideo() }
            var taken = 0
            for (v in ShortsLogic.dedupe(related)) {
                if (taken >= ShortsDiscover.RELATED_PER_SEED) break
                val id = ShortsLogic.clipId(v.url)
                if (id.isEmpty() || id in seen || v.url in seen || out.any { ShortsLogic.clipId(it.url) == id }) continue
                out.add(v)
                if (hop2) hop2Ids.add(id)
                offerDerived(v)
                taken++
            }
        }
        return ShortsSpread.spread(ShortsLogic.dedupe(out), dropHeld = false)
    }
}

/**
 * Outside clips first (related of his Shorts and normal videos, 2nd hop,
 * interest searches); his own channels (subscribed + watched) are one pool
 * capped at 25% of a page. Own channels fill a page only when nothing else
 * arrives, so the feed is never empty. Create stays cheap; extractors start
 * in background pumps.
 */
class DiscoverShortsPager(
    private val related: RelatedShortsPager,
    private val seen: MutableSet<String>,
    private val random: Random,
    private val extraSeeds: List<VideoItem> = emptyList(),
    private val ownKeys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet(),
) : Pager {
    private val own = java.util.concurrent.CopyOnWriteArrayList<Pager>()
    private val searches = java.util.concurrent.CopyOnWriteArrayList<Pager>()
    private val relatedBuf = ArrayDeque<VideoItem>()
    private val searchBuf = ArrayDeque<VideoItem>()
    private val ownBuf = ArrayDeque<VideoItem>()
    private val bufLock = Any()
    private var relatedJob = SupervisorJob()
    private var relatedScope = CoroutineScope(relatedJob + Dispatchers.IO)
    private var relatedStarted = false
    @Volatile private var sourcesDone = false
    @Volatile private var searchStarted = false
    @Volatile private var interestTitles: List<String> = emptyList()
    private var pages = 0
    private var logged = 0

    fun startRelated() {
        if (relatedJob.isCancelled) {
            relatedJob = SupervisorJob()
            relatedScope = CoroutineScope(relatedJob + Dispatchers.IO)
            relatedStarted = false
            sourcesDone = false
            searchStarted = false
        }
        if (relatedStarted) return
        relatedStarted = true
        ShortsFeed.lastFail = null
        relatedScope.launch { startSources() }
    }

    private suspend fun startSources() {
        try {
        runCatching { ShortsFeed.historyIds().forEach { seen.add(it) } }
        val watched = runCatching { ShortsFeed.watchedChannelUrls() }.getOrDefault(emptyList())
        val subList = runCatching { Subs.all() }.getOrDefault(emptyList())
        (watched + subList.map { it.url }).forEach { ownKeys.add(Recommender.channelKey(it, "")) }
        val liked = runCatching { Likes.liked() }.getOrDefault(emptyList())
        val recent = runCatching { History.recent(60).map { it.video } }.getOrDefault(emptyList())
        val normal = (liked + recent).filter { !it.isShortClip() }
        val shortsWatched = runCatching { History.recentShorts() }.getOrDefault(emptyList())
        interestTitles = (liked + recent + shortsWatched).map { it.title }
        val seeds = ShortsDiscover.seedUrls(
            current = extraSeeds,
            finished = runCatching { History.finishedShorts() }.getOrDefault(emptyList()),
            liked = liked.filter { it.isShortClip() },
            watched = shortsWatched,
            normal = normal,
        )
        seeds.forEach { related.offerSeed(it) }
        pump(relatedBuf) { if (related.hasMore) related.next() else emptyList() }
        // own pool: Shorts tabs of watched + subscribed channels (one bad channel must not stop the others)
        val ownUrls = LinkedHashMap<String, String?>()
        watched.forEach { ownUrls[it] = null }
        subList.take(ShortsDiscover.SUB_SOURCE_CAP).forEach { if (it.url !in ownUrls) ownUrls[it.url] = it.name }
        for ((url, name) in ownUrls) runCatching {
            val p = ShortsTabPager(Repo.channelTab(url, ChannelTabs.SHORTS), url, name)
            own += p
            pump(ownBuf) { if (p.hasMore) p.next() else emptyList() }
        }
        } finally {
            sourcesDone = true
        }
    }

    /** Interest searches ("<topic> #shorts"), started only when outside clips run short. */
    private fun startSearch() {
        if (searchStarted) return
        searchStarted = true
        val queries = ShortsInterest.queries(interestTitles)
        for (q in queries) runCatching {
            val p = Repo.searchPager(q, "videos", true)
            searches += p
            pump(searchBuf) { if (p.hasMore) p.next().filter { ShortsInterest.keep(it) } else emptyList() }
        }
    }

    private fun pump(buf: ArrayDeque<VideoItem>, fetch: suspend () -> List<VideoItem>) {
        relatedScope.launch {
            var emptyStreak = 0
            while (isActive && emptyStreak < ShortsLogic.SEARCH_ATTEMPTS) {
                val batch = try {
                    fetch()
                } catch (e: Throwable) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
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
            searchBuf.clear()
            ownBuf.clear()
        }
    }

    private fun drain(buf: ArrayDeque<VideoItem>): List<VideoItem> = synchronized(bufLock) {
        buildList { while (buf.isNotEmpty()) add(buf.removeFirst()) }
    }

    private fun pending(buf: ArrayDeque<VideoItem>): Boolean = synchronized(bufLock) { buf.isNotEmpty() }
    private fun size(buf: ArrayDeque<VideoItem>): Int = synchronized(bufLock) { buf.size }

    private fun requeue(src: List<VideoItem>, buf: ArrayDeque<VideoItem>, used: Set<String>) {
        val left = src.filter {
            val id = ShortsLogic.clipId(it.url)
            it.url.isNotEmpty() && id !in used && it.url !in used
        }
        if (left.isEmpty()) return
        synchronized(bufLock) { left.asReversed().forEach { buf.addFirst(it) } }
    }

    private fun outsideLeft() = !sourcesDone || related.hasMore || pending(relatedBuf) ||
        !searchStarted || searches.any { it.hasMore } || pending(searchBuf)

    override val hasMore get() = outsideLeft() || own.any { it.hasMore } || pending(ownBuf)

    override suspend fun next(): List<VideoItem> {
        startRelated()
        val start = System.currentTimeMillis()
        val waitMs = if (pages == 0) ShortsDiscover.FIRST_WAIT_MS else ShortsDiscover.FILL_TIMEOUT_MS
        val deadline = start + waitMs
        val fallbackAt = start + ShortsDiscover.OWN_FALLBACK_MS + if (pages == 0) 0 else 1_000
        val relatedPrefUntil = if (pages == 0) start + ShortsDiscover.RELATED_PREF_MS else 0L
        while (true) {
            val now = System.currentTimeMillis()
            if (sourcesDone && size(relatedBuf) < ShortsDiscover.PAGE / 2) startSearch()
            val remaining = deadline - now
            if (remaining > 0 && !pending(relatedBuf) && !pending(searchBuf) && !pending(ownBuf)) {
                withTimeoutOrNull(minOf(remaining, 400)) {
                    while (!pending(relatedBuf) && !pending(searchBuf) && !pending(ownBuf) && isActive) delay(50)
                }
            }
            if (pages == 0 && !pending(relatedBuf) && System.currentTimeMillis() < relatedPrefUntil) {
                withTimeoutOrNull(relatedPrefUntil - System.currentTimeMillis()) {
                    while (!pending(relatedBuf) && isActive) delay(50)
                }
            }
            val rel = drain(relatedBuf)
            val found = drain(searchBuf)
            val ownItems = drain(ownBuf)
            val (hop2, rel1) = rel.partition { ShortsLogic.clipId(it.url) in related.hop2Ids }
            val hidden = hiddenLists()
            val t = System.currentTimeMillis()
            val allowFallback = t >= fallbackAt || t >= deadline || !outsideLeft()
            val page = ShortsDiscover.composePage(
                rel1, hop2, found, ownItems, ownKeys, seen, hidden.first, hidden.second, allowFallback,
            )
            val mixed = page.items
            mixed.forEach {
                seen.add(ShortsLogic.clipId(it.url))
                related.offerDerived(it)
            }
            val used = mixed.map { ShortsLogic.clipId(it.url) }.toSet()
            requeue(rel, relatedBuf, used)
            requeue(found, searchBuf, used)
            requeue(ownItems, ownBuf, used)
            if (mixed.isNotEmpty()) {
                pages++
                logPage(page)
                return mixed
            }
            if (t >= deadline) break
            delay(ShortsDiscover.RELATED_WAIT_MS)
        }
        return emptyList()
    }

    /** Info line in บันทึกปัญหา: first pages and fallback pages only (not spammy). */
    private fun logPage(page: ShortsDiscover.Page) {
        if (logged >= 3 && !page.fallback) return
        if (logged >= 10) return
        logged++
        runCatching { ProblemLog.info(page.summary(pages)) }
    }
}

private fun hiddenLists(): Pair<Set<String>, Set<String>> {
    val snap = runCatching { HiddenRecs.snapshot() }.getOrNull() ?: return emptySet<String>() to emptySet()
    return snap.videos.keys to snap.channels
}
