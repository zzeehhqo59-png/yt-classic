package com.bear.ytclassic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.Random

/**
 * Shorts tab feed. NewPipeExtractor 0.27.1 has no YouTube Shorts kiosk, so this
 * imitates a random feed: shuffled mix of ChannelTabs.SHORTS from subscriptions,
 * short-form items on the default trending kiosk, and Shorts from the user's
 * past search terms. Already-watched (history) and already-shown (session) URLs
 * are skipped; pages are deduped; [hasMore] stays true while any source can page.
 */
object ShortsFeed {
    const val SEARCH_TERM_CAP = 6

    suspend fun create(): Pager = withContext(Dispatchers.IO) {
        val seen = ShortsMixer.seenSet(ShortsSeen.snapshot(), historyUrls())
        val sources = ArrayList<Pager>()
        val channels = Subs.all().take(ShortsLogic.SUB_CHANNEL_CAP)
        sources += channels.map { Repo.channelTab(it.url, ChannelTabs.SHORTS) }
        trendingPager()?.let { sources += it }
        val terms = SearchHistory.all().map { it.trim() }.filter { it.isNotEmpty() }.take(SEARCH_TERM_CAP)
        sources += terms.map { onlyShorts(Repo.searchPager(it, "videos")) }
        if (sources.isEmpty()) {
            sources += onlyShorts(Repo.searchPager(ShortsLogic.FALLBACK_QUERY, "videos"))
        }
        MixedShortsPager(sources, seen, Random())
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

/** Pulls the next page from every source, then shuffles unseen clips together. */
class MixedShortsPager(
    private val sources: List<Pager>,
    private val seen: MutableSet<String>,
    private val random: Random,
) : Pager {
    override val hasMore get() = sources.any { it.hasMore }
    override suspend fun next(): List<VideoItem> {
        var tries = 0
        while (tries < ShortsLogic.SEARCH_ATTEMPTS && hasMore) {
            val buckets = coroutineScope {
                sources.filter { it.hasMore }.map { p ->
                    async { runCatching { p.next() }.getOrDefault(emptyList()) }
                }.awaitAll()
            }
            val hidden = hiddenLists()
            val mixed = ShortsMixer.mix(buckets, seen, random, hidden.first, hidden.second)
            mixed.forEach { seen.add(it.url); ShortsSeen.mark(it.url) }
            if (mixed.isNotEmpty()) return mixed
            tries++
        }
        return emptyList()
    }
}

private fun hiddenLists(): Pair<Set<String>, Set<String>> {
    val snap = runCatching { HiddenRecs.snapshot() }.getOrNull() ?: return emptySet<String>() to emptySet()
    return snap.videos.keys to snap.channels
}
