package com.bear.ytclassic

import kotlin.coroutines.cancellation.CancellationException

/**
 * Hardened ChannelTabs.SHORTS source: a page that fails to parse (e.g. a
 * members-only lockup) does not stop the feed; the channel is dropped after
 * [MAX_FAILS] failures in a row. Items get the requested channel stamped and
 * unplayable (members / paid / upcoming / live) clips are skipped.
 */
class ShortsTabPager(
    private val inner: Pager,
    private val channelUrl: String,
    private val channelName: String? = null,
) : Pager {
    private var fails = 0

    override val hasMore get() = fails < MAX_FAILS && runCatching { inner.hasMore }.getOrDefault(false)

    override suspend fun next(): List<VideoItem> {
        val raw = try {
            inner.next().also { fails = 0 }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            fails++
            ShortsFeed.lastFail = e
            return emptyList()
        }
        return raw.mapNotNull { v -> runCatching { ShortsSpread.stamp(v, channelUrl, channelName) }.getOrNull() }
            .filter { it.url.isNotEmpty() && it.isShortClip() && it.unplayableBadge() == null && !it.live }
    }

    companion object { const val MAX_FAILS = 2 }
}
