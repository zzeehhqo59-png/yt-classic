package com.bear.ytclassic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Shorts tab feed. NewPipeExtractor 0.27.1 has no YouTube Shorts kiosk
 * (kiosks are Trending / Live / trending_gaming / trending_movies_and_shows /
 * trending_music / trending_podcasts_episodes only). The tab is built from
 * ChannelTabs.SHORTS of subscribed channels, interleaved; if that is empty,
 * it falls back to a search for "shorts" (no shorts content filter exists)
 * keeping only short-form items, then to short-form items on the default
 * trending kiosk.
 */
object ShortsFeed {
    suspend fun create(): Pager = withContext(Dispatchers.IO) {
        val fromSubs = fromSubscriptions()
        if (fromSubs != null) fromSubs else fallbackPager()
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

    private suspend fun fromSubscriptions(): Pager? {
        val channels = Subs.all().take(ShortsLogic.SUB_CHANNEL_CAP)
        if (channels.isEmpty()) return null
        val pagers = channels.map { Repo.channelTab(it.url, ChannelTabs.SHORTS) }
        val firstLists = coroutineScope {
            pagers.map { p -> async { runCatching { p.next() }.getOrDefault(emptyList()) } }.awaitAll()
        }
        val first = ShortsLogic.interleave(firstLists)
        if (first.isEmpty()) return null
        return PrefetchPager(first, ChannelShortsPager(pagers))
    }

    private fun fallbackPager(): Pager {
        val search = onlyShorts(Repo.searchPager(ShortsLogic.FALLBACK_QUERY, "videos"))
        return FallbackPager(search)
    }

    internal suspend fun trendingShorts(): List<VideoItem> = withContext(Dispatchers.IO) {
        val kiosks = ServiceList.YouTube.kioskList
        val id = runCatching { kiosks.defaultKioskId }.getOrNull() ?: return@withContext emptyList()
        val page = runCatching {
            ListPager(kiosks.getExtractorById(id, null)) { items ->
                items.filterIsInstance<StreamInfoItem>().filter { it.isShort() }.map { it.toVideo() }
            }.next()
        }.getOrDefault(emptyList())
        ShortsLogic.dedupe(page)
    }
}

/** Yields [first] once, then delegates to [rest]. */
class PrefetchPager(first: List<VideoItem>, private val rest: Pager) : Pager {
    private var pending: List<VideoItem>? = first
    override val hasMore get() = pending != null || rest.hasMore
    override suspend fun next(): List<VideoItem> {
        val p = pending
        if (p != null) { pending = null; return p }
        return rest.next()
    }
}

private class ChannelShortsPager(private val pagers: List<Pager>) : Pager {
    override val hasMore get() = pagers.any { it.hasMore }
    override suspend fun next(): List<VideoItem> = coroutineScope {
        val lists = pagers.filter { it.hasMore }.map { p ->
            async { runCatching { p.next() }.getOrDefault(emptyList()) }
        }.awaitAll()
        ShortsLogic.interleave(lists)
    }
}

private class FallbackPager(private val search: Pager) : Pager {
    private var trendingDone = false
    override val hasMore get() = search.hasMore || !trendingDone
    override suspend fun next(): List<VideoItem> {
        if (search.hasMore) {
            val found = search.next()
            if (found.isNotEmpty()) return found
        }
        if (!trendingDone) {
            trendingDone = true
            return ShortsFeed.trendingShorts()
        }
        return emptyList()
    }
}
