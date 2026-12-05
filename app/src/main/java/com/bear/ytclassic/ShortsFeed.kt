package com.bear.ytclassic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.ArrayDeque

/**
 * Shorts tab feed (6.3.1, the pre-6.0.27 mix): general Shorts searches
 * ([ShortsDiscover.QUERIES], filter "all", short-form only) plus Shorts found in
 * YouTube kiosks other than LIVE.
 * NewPipeExtractor 0.27.1 has no YouTube Shorts kiosk. Uses only YouTube-marked short-form items ([StreamInfoItem.isShortFormContent],
 * `/shorts/` URLs, reel items). Already-shown (persisted videoId), watched and hidden
 * clips are skipped. Localization is the app-wide `th`/`TH` NewPipe init.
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

    /** Kiosks except LIVE, as pagers of marked Shorts only. */
    internal fun kioskPagers(): List<Pager> {
        val kiosks = runCatching { ServiceList.YouTube.kioskList }.getOrNull() ?: return emptyList()
        val ids = runCatching { ShortsDiscover.kioskIds(kiosks.availableKiosks) }.getOrDefault(emptyList())
        return ids.mapNotNull { id ->
            runCatching {
                ListPager(kiosks.getExtractorById(id, null)) { items ->
                    items.filterIsInstance<StreamInfoItem>().filter { it.isShort() }.map { it.toVideo() }
                }
            }.getOrNull()
        }
    }

    internal fun historyIds(): Set<String> =
        runCatching {
            History.recentShorts(500).map { ShortsLogic.clipId(it.url) }.filter { it.isNotEmpty() }.toSet()
        }.getOrDefault(emptySet())

    fun startDiscoverRelated(pager: Pager) {
        (pager as? DiscoverShortsPager)?.startRelated()
    }

    fun releaseDiscover(pager: Pager?) {
        (pager as? DiscoverShortsPager)?.release()
    }
}

/**
 * Search and kiosk pumps fill buffers in the background; [next] returns as soon as
 * one clip can be shown. Create stays cheap.
 */
class DiscoverShortsPager(private val seen: MutableSet<String>) : Pager {
    private val search = java.util.concurrent.CopyOnWriteArrayList<Pager>()
    private val kiosk = java.util.concurrent.CopyOnWriteArrayList<Pager>()
    private val searchBuf = ArrayDeque<VideoItem>()
    private val kioskBuf = ArrayDeque<VideoItem>()
    private val bufLock = Any()
    private var job = SupervisorJob()
    private var scope = CoroutineScope(job + Dispatchers.IO)
    private var started = false
    @Volatile private var sourcesDone = false
    private var pages = 0
    private var logged = 0

    fun startRelated() {
        if (job.isCancelled) {
            job = SupervisorJob()
            scope = CoroutineScope(job + Dispatchers.IO)
            started = false
            sourcesDone = false
        }
        if (started) return
        started = true
        ShortsFeed.lastFail = null
        scope.launch { startSources() }
    }

    private fun startSources() {
        try {
            for (q in ShortsDiscover.QUERIES) runCatching {
                val p = Repo.searchPager(q, ShortsDiscover.SEARCH_FILTER, true)
                search += p
                pump(searchBuf) { if (p.hasMore) p.next().filter { ShortsDiscover.keep(it) } else emptyList() }
            }
            for (p in ShortsFeed.kioskPagers()) {
                kiosk += p
                pump(kioskBuf) { if (p.hasMore) p.next().filter { ShortsDiscover.keep(it) } else emptyList() }
            }
        } finally {
            sourcesDone = true
        }
    }

    private fun pump(buf: ArrayDeque<VideoItem>, fetch: suspend () -> List<VideoItem>) {
        scope.launch {
            var emptyStreak = 0
            while (isActive && emptyStreak < ShortsLogic.SEARCH_ATTEMPTS) {
                // enough buffered: wait instead of paging the source dry
                if (synchronized(bufLock) { buf.size } >= ShortsDiscover.PAGE * 3) { delay(ShortsDiscover.POLL_MS); continue }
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
        job.cancel()
        synchronized(bufLock) {
            searchBuf.clear()
            kioskBuf.clear()
        }
    }

    private fun drain(buf: ArrayDeque<VideoItem>): List<VideoItem> = synchronized(bufLock) {
        buildList { while (buf.isNotEmpty()) add(buf.removeFirst()) }
    }

    private fun pending(): Boolean = synchronized(bufLock) { searchBuf.isNotEmpty() || kioskBuf.isNotEmpty() }

    private fun requeue(src: List<VideoItem>, buf: ArrayDeque<VideoItem>, used: Set<String>) {
        val left = src.filter {
            val id = ShortsLogic.clipId(it.url)
            it.url.isNotEmpty() && id !in used && id !in seen
        }
        if (left.isEmpty()) return
        synchronized(bufLock) { left.asReversed().forEach { buf.addFirst(it) } }
    }

    override val hasMore get() =
        !sourcesDone || pending() || search.any { it.hasMore } || kiosk.any { it.hasMore }

    override suspend fun next(): List<VideoItem> {
        startRelated()
        val waitMs = if (pages == 0) ShortsDiscover.FIRST_WAIT_MS else ShortsDiscover.FILL_TIMEOUT_MS
        val deadline = System.currentTimeMillis() + waitMs
        while (true) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining > 0 && !pending()) {
                withTimeoutOrNull(minOf(remaining, 400)) { while (!pending() && isActive) delay(50) }
            }
            val found = drain(searchBuf)
            val fromKiosk = drain(kioskBuf)
            val hidden = hiddenLists()
            val page = ShortsDiscover.composePage(found, fromKiosk, seen, hidden.first, hidden.second)
            val used = page.items.map { ShortsLogic.clipId(it.url) }.toSet()
            seen.addAll(used)
            requeue(found, searchBuf, used)
            requeue(fromKiosk, kioskBuf, used)
            if (page.items.isNotEmpty()) {
                pages++
                logPage(page)
                return page.items
            }
            if (System.currentTimeMillis() >= deadline || (sourcesDone && !hasMore)) break
            delay(ShortsDiscover.POLL_MS)
        }
        return emptyList()
    }

    /** Info line in บันทึกปัญหา for the first pages only (not spammy). */
    private fun logPage(page: ShortsDiscover.Page) {
        if (logged >= 3) return
        logged++
        runCatching { ProblemLog.info(page.summary(pages)) }
    }
}

private fun hiddenLists(): Pair<Set<String>, Set<String>> {
    val snap = runCatching { HiddenRecs.snapshot() }.getOrNull() ?: return emptySet<String>() to emptySet()
    return snap.videos.keys to snap.channels
}
