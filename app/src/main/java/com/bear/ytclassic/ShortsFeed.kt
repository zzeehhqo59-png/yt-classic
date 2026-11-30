package com.bear.ytclassic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
    suspend fun create(extraSeeds: List<VideoItem> = emptyList()): Pager = withContext(Dispatchers.IO) {
        val seen = ShortsMixer.seenSet(ShortsSeen.snapshot(), historyUrls())
        extraSeeds.forEach { if (it.url.isNotEmpty()) seen.add(it.url) }
        val seeds = ShortsDiscover.seedUrls(
            current = extraSeeds,
            finished = runCatching { History.finishedShorts() }.getOrDefault(emptyList()),
            liked = runCatching { Likes.liked().filter { it.isShortClip() } }.getOrDefault(emptyList()),
            watched = runCatching { History.recentShorts() }.getOrDefault(emptyList()),
        )
        val related = RelatedShortsPager(seeds, seen)
        val fill = ArrayList<Pager>()
        trendingPager()?.let { fill += it }
        fill += onlyShorts(Repo.searchPager(ShortsDiscover.HASH_QUERY, "videos"))
        fill += onlyShorts(Repo.searchPager(ShortsLogic.FALLBACK_QUERY, "videos"))
        val channels = Subs.all().take(ShortsDiscover.SUB_SOURCE_CAP)
        val subs = channels.map { Repo.channelTab(it.url, ChannelTabs.SHORTS) }
        DiscoverShortsPager(related, fill, subs, seen, Random())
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

    private fun trendingPager(): Pager? {
        val kiosks = runCatching { ServiceList.YouTube.kioskList }.getOrNull() ?: return null
        val id = runCatching { kiosks.defaultKioskId }.getOrNull() ?: return null
        return runCatching {
            ListPager(kiosks.getExtractorById(id, null)) { items ->
                items.filterIsInstance<StreamInfoItem>().filter { it.isShort() }.map { it.toVideo() }
            }
        }.getOrNull()
    }

    private fun historyUrls(): Set<String> =
        runCatching { History.recent(500).map { it.video.url }.toSet() }.getOrDefault(emptySet())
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

/** Pulls related first, then fill sources, then a small subscription share, and shuffles. */
class DiscoverShortsPager(
    private val related: RelatedShortsPager,
    private val fill: List<Pager>,
    private val subs: List<Pager>,
    private val seen: MutableSet<String>,
    private val random: Random,
) : Pager {
    override val hasMore get() = related.hasMore || fill.any { it.hasMore } || subs.any { it.hasMore }

    override suspend fun next(): List<VideoItem> {
        var tries = 0
        while (tries < ShortsLogic.SEARCH_ATTEMPTS && hasMore) {
            val (rel, fillItems, subItems) = coroutineScope {
                val relD = async { if (related.hasMore) runCatching { related.next() }.getOrDefault(emptyList()) else emptyList() }
                val fillD = async { pull(fill) }
                val subD = async { pull(subs) }
                Triple(relD.await(), fillD.await(), subD.await())
            }
            val hidden = hiddenLists()
            val mixed = ShortsDiscover.compose(rel, fillItems, subItems, seen, hidden.first, hidden.second, random)
            mixed.forEach {
                seen.add(it.url)
                ShortsSeen.mark(it.url)
                related.offerSeed(it.url)
            }
            if (mixed.isNotEmpty()) return mixed
            tries++
        }
        return emptyList()
    }

    private suspend fun pull(sources: List<Pager>): List<VideoItem> {
        if (sources.none { it.hasMore }) return emptyList()
        return coroutineScope {
            sources.filter { it.hasMore }.map { p ->
                async { runCatching { p.next() }.getOrDefault(emptyList()) }
            }.awaitAll()
        }.flatten()
    }
}

private fun hiddenLists(): Pair<Set<String>, Set<String>> {
    val snap = runCatching { HiddenRecs.snapshot() }.getOrNull() ?: return emptySet<String>() to emptySet()
    return snap.videos.keys to snap.channels
}
