package com.bear.ytclassic

import android.content.Context
import com.google.android.exoplayer2.database.StandaloneDatabaseProvider
import com.google.android.exoplayer2.upstream.DataSource
import com.google.android.exoplayer2.upstream.cache.CacheDataSource
import com.google.android.exoplayer2.upstream.cache.LeastRecentlyUsedCacheEvictor
import com.google.android.exoplayer2.upstream.cache.SimpleCache
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File

/**
 * Bounded ExoPlayer 2.19.1 [SimpleCache] for Shorts so a swipe back to a recent
 * neighbor can resume from disk without another network fetch.
 */
object ShortsCache {
    const val MAX_BYTES = 96L * 1024 * 1024

    @Volatile private var cache: SimpleCache? = null
    @Volatile private var factory: DataSource.Factory? = null

    @Synchronized
    fun wrap(ctx: Context, upstream: DataSource.Factory): DataSource.Factory {
        factory?.let { return it }
        val app = ctx.applicationContext
        val dir = File(app.cacheDir, "shorts-exo")
        if (cache == null) {
            cache = SimpleCache(
                dir,
                LeastRecentlyUsedCacheEvictor(MAX_BYTES),
                StandaloneDatabaseProvider(app),
            )
        }
        return CacheDataSource.Factory()
            .setCache(cache!!)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .also { factory = it }
    }

    fun bytes(): Long = cache?.cacheSpace ?: 0L

    fun evictInfo(info: StreamInfo) {
        val urls = buildList {
            info.videoStreams.forEach { add(it.content) }
            info.audioStreams.forEach { add(it.content) }
            info.videoOnlyStreams.forEach { add(it.content) }
        }
        evictUrls(urls)
    }

    fun evictUrls(urls: Collection<String>) {
        val c = cache ?: return
        for (u in urls) {
            if (u.isNullOrBlank()) continue
            runCatching { c.removeResource(u) }
        }
    }
}
