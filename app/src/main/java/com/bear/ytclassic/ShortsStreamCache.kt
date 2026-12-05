package com.bear.ytclassic

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * Shared in-memory [StreamInfo] cache keyed by videoId, used by related-item
 * fetch and [ShortsPrepare] so each clip costs one [StreamInfo.getInfo].
 */
object ShortsStreamCache {
    const val TTL_MS = 30L * 60_000L
    const val CAP = 12
    const val PREFETCH = 3
    const val PREFETCH_CONCURRENCY = 2

    private data class Ent(val info: StreamInfo, val at: Long)

    private val lock = Any()
    private val map = LinkedHashMap<String, Ent>()
    private val inflight = HashMap<String, CompletableDeferred<StreamInfo>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefetchSem = Semaphore(PREFETCH_CONCURRENCY)

    fun key(url: String): String = ShortsLogic.clipId(url)

    fun get(url: String): StreamInfo? {
        val id = key(url)
        if (id.isEmpty()) return null
        synchronized(lock) {
            val e = map[id] ?: return null
            if (System.currentTimeMillis() - e.at > TTL_MS) {
                map.remove(id)
                return null
            }
            map.remove(id)
            map[id] = e
            return e.info
        }
    }

    fun put(url: String, info: StreamInfo) {
        val id = key(url)
        if (id.isEmpty()) return
        synchronized(lock) {
            map.remove(id)
            map[id] = Ent(info, System.currentTimeMillis())
            while (map.size > CAP) map.remove(map.keys.first())
        }
    }

    fun evict(url: String) {
        val id = key(url)
        synchronized(lock) { map.remove(id) }
    }

    suspend fun getOrFetch(url: String): StreamInfo {
        get(url)?.let { return it }
        val id = key(url)
        val existing: CompletableDeferred<StreamInfo>?
        val created: CompletableDeferred<StreamInfo>?
        synchronized(lock) {
            get(url)?.let { return it }
            existing = inflight[id]
            if (existing != null) {
                created = null
            } else {
                val d = CompletableDeferred<StreamInfo>()
                inflight[id] = d
                created = d
            }
        }
        if (created == null) return existing!!.await()
        try {
            val info = Repo.stream(url)
            put(url, info)
            created.complete(info)
            return info
        } catch (e: Throwable) {
            created.completeExceptionally(e)
            throw e
        } finally {
            synchronized(lock) { if (inflight[id] === created) inflight.remove(id) }
        }
    }

    fun prefetch(urls: List<String>) {
        val take = urls.filter { it.isNotEmpty() && get(it) == null }.distinctBy { key(it) }.take(PREFETCH)
        if (take.isEmpty()) return
        scope.launch {
            take.map { u ->
                async { prefetchSem.withPermit { runCatching { getOrFetch(u) } } }
            }.awaitAll()
        }
    }

    /** Cheap background getInfo so the extractor is warm when the first clip plays. */
    fun warm(url: String?) {
        if (url.isNullOrEmpty()) return
        scope.launch { runCatching { getOrFetch(url) } }
    }
}
