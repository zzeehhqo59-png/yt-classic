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
 * short-form of current / watched / finished / liked clips, and
 * [ChannelTabs.SHORTS] of subscriptions and of channels the user actually
 * watches. No keyword search and no default-kiosk (LIVE) trending fill.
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
        DiscoverShortsPager(RelatedShortsPager(emptyList(), seen), seen, Random(), extraSeeds)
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
 * Fetches [StreamInfo] related items (via the shared [ShortsStreamCache]),
 * keeps short-form only, and queues new URLs so the chain can continue.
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
        while (out.size < ShortsDiscover.PAGE && queue.isNotEmpty() && tries < 4) {
            val url = queue.removeFirst()
            if (!used.add(url)) continue
            tries++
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
                offerSeed(v.url)
                taken++
            }
        }
        return ShortsSpread.spread(ShortsLogic.dedupe(out), dropHeld = false)
    }
}

/**
 * Related of the user's interests first, then ChannelTabs.SHORTS of watched
 * channels, plus a small subscription share. Create stays cheap; extractors
 * start in background pumps.
 */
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
        runCatching { ShortsFeed.historyIds().forEach { seen.add(it) } }
        val seeds = ShortsDiscover.seedUrls(
            current = extraSeeds,
            finished = runCatching { History.finishedShorts() }.getOrDefault(emptyList()),
            liked = runCatching { Likes.liked().filter { it.isShortClip() } }.getOrDefault(emptyList()),
            watched = runCatching { History.recentShorts() }.getOrDefault(emptyList()),
        )
        seeds.forEach { related.offerSeed(it) }
        pump(relatedBuf) { if (related.hasMore) related.next() else emptyList() }
        val watched = runCatching { ShortsFeed.watchedChannelUrls() }.getOrDefault(emptyList())
        val watchedSet = watched.toSet()
        // one bad channel (parse / handler failure) must not stop the others
        for (url in watched) runCatching {
            val p = ShortsTabPager(Repo.channelTab(url, ChannelTabs.SHORTS), url)
            fill += p
            pump(fillBuf) { if (p.hasMore) p.next() else emptyList() }
        }
        val subList = runCatching { Subs.all().take(ShortsDiscover.SUB_SOURCE_CAP) }.getOrDefault(emptyList())
        for (ch in subList) runCatching {
            if (ch.url in watchedSet) return@runCatching
            val p = ShortsTabPager(Repo.channelTab(ch.url, ChannelTabs.SHORTS), ch.url, ch.name)
            subs += p
            pump(subBuf) { if (p.hasMore) p.next() else emptyList() }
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
        val left = src.filter {
            val id = ShortsLogic.clipId(it.url)
            it.url.isNotEmpty() && id !in used && it.url !in used
        }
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
        val relatedPrefUntil = if (pages == 0) System.currentTimeMillis() + ShortsDiscover.RELATED_PREF_MS else 0L
        while (System.currentTimeMillis() < deadline) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining > 0 && !pending(fillBuf) && !pending(relatedBuf) && !pending(subBuf)) {
                withTimeoutOrNull(minOf(remaining, 400)) {
                    while (!pending(fillBuf) && !pending(relatedBuf) && !pending(subBuf) && isActive) {
                        delay(50)
                    }
                }
            }
            if (pages == 0 && pending(fillBuf) && !pending(relatedBuf) && System.currentTimeMillis() < relatedPrefUntil) {
                withTimeoutOrNull(relatedPrefUntil - System.currentTimeMillis()) {
                    while (!pending(relatedBuf) && isActive) delay(50)
                }
            }
            val fillItems = drain(fillBuf)
            val rel = drain(relatedBuf)
            val subItems = drain(subBuf)
            val hidden = hiddenLists()
            val mixed = ShortsDiscover.compose(rel, fillItems, subItems, seen, hidden.first, hidden.second, random)
            mixed.forEach {
                seen.add(ShortsLogic.clipId(it.url))
                related.offerSeed(it.url)
            }
            val used = mixed.map { ShortsLogic.clipId(it.url) }.toSet()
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
