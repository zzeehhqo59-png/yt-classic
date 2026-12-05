package com.bear.ytclassic

import android.content.Intent
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.comments.CommentsInfo

/** Wires the vertical Shorts pager, shared player, load-more, and empty/error chrome. */
class ShortsController(
    private val root: View,
    private val scope: CoroutineScope,
) : ShortsPageHost {
    private val pager: ViewPager2 = root.findViewById(R.id.shortsPager)
    private val progress: View = root.findViewById(R.id.progress)
    private val errorBox: View = root.findViewById(R.id.errorBox)
    private val errorText: TextView = root.findViewById(R.id.errorText)
    private val emptyBox: View = root.findViewById(R.id.emptyBox)
    private val emptyText: TextView = root.findViewById(R.id.emptyText)
    private val topBar: View = root.findViewById(R.id.shortsTopBar)
    private val muteBtn: ImageButton = root.findViewById(R.id.shortsMute)
    private val adapter = ShortsPagerAdapter(this)
    private val footer = ShortsFooterAdapter { reloadFromEnd() }
    private val emptyReload: TextView = root.findViewById(R.id.emptyReload)
    private var feed: Pager? = null
    private var moreJob: Job? = null
    private var tick: Job? = null
    private var uiJob: Job? = null
    private var window: android.view.Window? = null
    private var lightBarsWas: Boolean? = null
    private var chromeHiddenFlag = false
    private var commentsOpenFlag = false
    private var leftIdle = false
    private var lastPageSelectedAt = 0L
    private var firstFrameAt = 0L
    private var playAt = 0L
    private var feedTapAt = 0L
    private val commentsCache = HashMap<String, CommentsInfo>()

    init {
        pager.orientation = ViewPager2.ORIENTATION_VERTICAL
        pager.offscreenPageLimit = 1
        pager.adapter = ConcatAdapter(adapter, footer)
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrollStateChanged(state: Int) {
                if (state != ViewPager2.SCROLL_STATE_IDLE) leftIdle = true
            }
            override fun onPageSelected(position: Int) {
                lastPageSelectedAt = SystemClock.uptimeMillis()
                if (ShortsAhead.onFooter(position, adapter.items.size)) {
                    // end page: stop the clip above, keep fetching; clips arriving continue automatically
                    ShortsPlayback.pause()
                    loadMore()
                    return
                }
                adapter.markCurrent(position)
                bindCurrent()
                if (ShortsLogic.shouldLoadMore(position, adapter.items.size, feed?.hasMore == true)) loadMore()
            }
        })
        root.findViewById<View>(R.id.btnRetry).setOnClickListener { retry() }
        emptyText.text = ShortsLogic.EMPTY_MESSAGE
        emptyReload.text = ShortsAhead.RELOAD_TEXT
        emptyReload.setOnClickListener { reloadFromEnd() }
        val strip = root.findViewById<View>(R.id.shortsStatusStrip)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val status = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val h = ShortsInsets.statusStripHeight(status.top, cutout.top)
            val lp = strip.layoutParams
            if (lp.height != h) {
                lp.height = h
                strip.layoutParams = lp
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)
        muteBtn.setOnClickListener {
            val muted = ShortsPlayback.toggleMute()
            syncMute()
            Toast.makeText(root.context, if (muted) "ปิดเสียงแล้ว" else "เปิดเสียงแล้ว", Toast.LENGTH_SHORT).show()
        }
        root.findViewById<View>(R.id.shortsSearch).setOnClickListener {
            root.context.startActivity(Intent(root.context, SearchActivity::class.java))
        }
        root.findViewById<View>(R.id.shortsMore).setOnClickListener { openMenu() }
        syncMute()
    }

    fun attachWindow(w: android.view.Window) { window = w }

    /** True after [load] or [loadFeed] has been called, including an in-flight feed fetch. */
    var loadStarted: Boolean = false
        private set

    /** True when the pager is showing a passed list (history / channel / search / a home-row tap). */
    var showingSession: Boolean = false
        private set

    fun load(items: List<VideoItem>, index: Int, pagerSrc: Pager?, fromSession: Boolean = false) {
        loadStarted = true
        showingSession = fromSession
        showChrome(loading = false, error = null, empty = items.isEmpty())
        if (items.isEmpty()) {
            if (fromSession) attachDiscover(items)
            else setFeed(pagerSrc)
            return
        }
        adapter.set(items, index)
        syncFooter()
        pager.setCurrentItem(index, false)
        pager.post { bindCurrent(); prefetchInfos() }
        if (fromSession) attachDiscover(items)
        else setFeed(pagerSrc)
    }

    private fun setFeed(pagerSrc: Pager?) {
        if (feed !== pagerSrc) ShortsFeed.releaseDiscover(feed)
        feed = pagerSrc
        if (pagerSrc != null) { ShortsFeed.startDiscoverRelated(pagerSrc); watchFresh(pagerSrc) }
    }

    private var freshJob: Job? = null

    /** While channels are still being fetched / dated, put clips newer than the queue right after the current one. */
    private fun watchFresh(p: Pager) {
        freshJob?.cancel()
        freshJob = scope.launch {
            var polls = 0
            while (isActive && feed === p) {
                insertFresh(p)
                if (!ShortsFeed.settling(p) || ++polls >= ShortsDiscover.FRESH_POLLS) break
                delay(ShortsDiscover.FRESH_POLL_MS)
            }
            if (isActive && feed === p) insertFresh(p)
        }
    }

    private suspend fun insertFresh(p: Pager) {
        val dates = withContext(Dispatchers.IO) { ShortsFeed.applyCachedDates(p) }
        var cur = pager.currentItem
        if (dates.isNotEmpty() && adapter.applyDatesAndResort(cur, dates)) pager.post { bindCurrent() }
        cur = pager.currentItem
        val first = adapter.items.getOrNull(cur + 1) ?: return
        val fresh = withContext(Dispatchers.IO) { ShortsFeed.takeNewer(p, first.uploadedMs) }
        if (fresh.isEmpty() || feed !== p) return
        // the user may have swiped meanwhile: insert after wherever they are now, never before it
        val at = pager.currentItem.coerceIn(0, adapter.items.lastIndex)
        ShortsSaved.save(ShortsSaved.merge(ShortsSaved.load(), fresh))
        val n = adapter.insertAfter(at, fresh)
        if (n > 0) { syncFooter(); prefetchInfos(); pager.post { bindCurrent() } } // new neighbour to warm
    }

    /** After opened clips (search / channel / history), continue with the discover feed. */
    private fun attachDiscover(opened: List<VideoItem>) {
        ShortsFeed.releaseDiscover(feed)
        feed = null
        moreJob?.cancel()
        scope.launch {
            val p = runCatching { ShortsFeed.create(extraSeeds = opened) }.getOrNull() ?: return@launch
            ShortsFeed.startDiscoverRelated(p)
            feed = p
            watchFresh(p)
            ShortsDbg.log("attachDiscover opened=${opened.size} pager=${adapter.items.size}")
            if (ShortsLogic.shouldLoadMore(pager.currentItem, adapter.items.size, p.hasMore)) loadMore()
        }
    }

    fun loadFeed() {
        loadStarted = true
        showingSession = false
        feedTapAt = SystemClock.elapsedRealtime(); firstFrameAt = 0L; playAt = 0L
        val hidden = runCatching { HiddenRecs.snapshot() }.getOrNull()
        val cached = ShortsSaved.visible(
            ShortsSaved.load(),
            hidden?.videos?.keys ?: emptySet(),
            hidden?.channels ?: emptySet(),
        )
        if (cached.isNotEmpty()) {
            ShortsDbg.log("feed cache size=${cached.size}")
            load(cached, 0, feed)
            refreshDiscover(append = true)
        } else {
            showChrome(loading = true, error = null, empty = false)
            refreshDiscover(append = false)
        }
    }

    /** Fetch a fresh discover page; [append] keeps already-shown (cached) clips on screen. */
    private fun refreshDiscover(append: Boolean) {
        moreJob?.cancel()
        moreJob = scope.launch {
            try {
                ShortsFeed.releaseDiscover(feed)
                val p = ShortsFeed.create(extraSeeds = adapter.items)
                ShortsFeed.startDiscoverRelated(p)
                val t0 = SystemClock.elapsedRealtime()
                val first = if (p.hasMore) p.next() else emptyList()
                ShortsDbg.log("feed first page size=${first.size} took=${SystemClock.elapsedRealtime() - t0}ms ids=${first.map { ShortsLogic.clipId(it.url) + if (it.url.contains("/shorts/")) ":s" else ":?" }}")
                feed = p
                val have = adapter.items.map { ShortsLogic.clipId(it.url) }.toSet()
                val fresh = first.filter {
                    val id = ShortsLogic.clipId(it.url)
                    it.url.isNotEmpty() && id !in have && !ShortsSeen.contains(it.url)
                }
                if (fresh.isNotEmpty()) {
                    ShortsSaved.save(ShortsSaved.merge(ShortsSaved.load(), fresh))
                    if (adapter.items.isEmpty()) load(fresh, 0, p)
                    else {
                        val endAt = adapter.items.size
                        val wasOnFooter = onFooter()
                        val n = adapter.insertAfter(pager.currentItem.coerceAtMost(adapter.items.lastIndex), fresh)
                        syncFooter()
                        if (n > 0 && wasOnFooter) pager.post { pager.setCurrentItem(endAt, false); adapter.markCurrent(endAt); bindCurrent() }
                        setFeed(p)
                        prefetchInfos()
                    }
                } else if (adapter.items.isEmpty()) {
                    showNoClips()
                } else setFeed(p)
            } catch (e: Throwable) {
                ProblemLog.failure(ProblemLogFormat.KIND_LOAD, "Shorts: โหลดฟีด", e)
                ShortsDbg.log("feed fail ${e.javaClass.simpleName}: ${e.message}")
                if (adapter.items.isEmpty()) showChrome(loading = false, error = Errors.list(e), empty = false)
            }
            // after this job ends: top the buffer up (or keep trying on the end page)
            pager.post {
                syncFooter()
                if (onFooter() || ShortsLogic.shouldLoadMore(pager.currentItem, adapter.items.size, feed?.hasMore == true)) loadMore()
            }
        }
    }

    fun onResume() {
        ShortsPlayback.onHostResumed()
        bindCurrent()
        startTick()
        applyKeepOn()
        applyStatusBars(light = false)
        syncMute()
    }

    fun onPause() {
        tick?.cancel()
        ShortsComments.dismiss()
        ShortsPlayback.onHostPaused()
        window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyStatusBars(light = true)
    }

    fun release() {
        tick?.cancel()
        uiJob?.cancel()
        moreJob?.cancel()
        freshJob?.cancel()
        ShortsComments.dismiss()
        ShortsFeed.releaseDiscover(feed)
        currentHolder()?.playerView?.let { ShortsPlayback.unbind(it) }
    }

    override fun pagerLeftIdle(): Boolean = leftIdle
    override fun notePointerDown() { leftIdle = pager.scrollState != ViewPager2.SCROLL_STATE_IDLE }
    override fun isCurrentPage(position: Int): Boolean = position == pager.currentItem
    override fun currentPageIndex(): Int = pager.currentItem
    override fun msSincePageSelected(): Long = SystemClock.uptimeMillis() - lastPageSelectedAt
    override fun chromeHidden(): Boolean = chromeHiddenFlag
    override fun commentsOpen(): Boolean = commentsOpenFlag
    override fun restoreChrome() {
        chromeHiddenFlag = false
        if (!commentsOpenFlag) topBar.visibility = View.VISIBLE
        adapter.syncChrome()
    }

    override fun onLike(item: VideoItem) {
        Likes.toggle(item, Likes.LIKE)
        adapter.refresh(item)
    }

    override fun onComment(item: VideoItem) {
        val topPx = shrinkForComments()
        val cached = commentsCache[item.url]
        if (cached != null) {
            ShortsComments.show(root.context, cached, topPx) { unshrink() }
            return
        }
        scope.launch {
            val info = withContext(Dispatchers.IO) {
                runCatching { CommentsInfo.getInfo(ServiceList.YouTube, item.url) }.getOrNull()
            }
            if (info == null) {
                unshrink()
                Toast.makeText(root.context, "โหลดความคิดเห็นไม่สำเร็จ", Toast.LENGTH_SHORT).show()
                return@launch
            }
            commentsCache[item.url] = info
            adapter.setCommentCount(item.url, info.commentsCount.toLong())
            if (!commentsOpenFlag) return@launch
            ShortsComments.show(root.context, info, topPx) { unshrink() }
        }
    }

    override fun onSave(item: VideoItem) {
        root.context.saveToPlaylist(item)
        adapter.refresh(item)
    }

    override fun onShare(item: VideoItem) {
        root.context.shareUrl(ShortsLogic.shareUrl(item.url))
    }

    override fun onFollow(item: VideoItem) {
        val o = ShortsPlayback.owner(item)
        val url = o.url
        if (url.isNullOrBlank()) return
        scope.launch(Dispatchers.IO) {
            if (Subs.isSubscribed(url)) Subs.remove(url)
            else Subs.add(Channel(url, o.name, o.avatar))
            withContext(Dispatchers.Main) { adapter.refresh(item) }
        }
    }

    private fun openMenu() {
        val item = adapter.items.getOrNull(pager.currentItem) ?: return
        ShortsMenu.show(root.context, item, object : ShortsMenu.Actions {
            override fun hideUi() {
                chromeHiddenFlag = true
                topBar.visibility = View.GONE
                adapter.syncChrome()
            }
            override fun hideVideo() {
                val item = adapter.items.getOrNull(pager.currentItem) ?: return
                scope.launch(Dispatchers.IO) { HiddenRecs.hideVideo(item.url, Recommender.channelKey(item)) }
                adapter.removeWhere { it.url == item.url }
                afterHide()
            }
            override fun hideChannel() {
                val item = adapter.items.getOrNull(pager.currentItem) ?: return
                val key = Recommender.channelKey(item)
                scope.launch(Dispatchers.IO) { HiddenRecs.hideChannel(key) }
                adapter.removeWhere { Recommender.channelKey(it) == key }
                syncFooter()
                afterHide()
            }
            override fun qualityChanged() {}
            override fun captionsChanged() {}
        })
    }

    private fun afterHide() {
        if (adapter.items.isEmpty()) {
            if (feed?.hasMore == true) loadMore()
            else showNoClips()
            return
        }
        pager.post {
            adapter.markCurrent(pager.currentItem)
            bindCurrent()
        }
    }

    private fun shrinkForComments(): Int {
        commentsOpenFlag = true
        topBar.visibility = View.GONE
        adapter.syncChrome()
        val dm = root.resources.displayMetrics
        val width = (dm.widthPixels * 0.38f).toInt().coerceAtLeast((120 * dm.density).toInt())
        val height = (width * 16f / 9f).toInt()
        val top = topBar.paddingTop + (8 * dm.density).toInt()
        val lp = pager.layoutParams as FrameLayout.LayoutParams
        lp.width = width
        lp.height = height
        lp.gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
        lp.topMargin = top
        pager.layoutParams = lp
        return top + height + (8 * dm.density).toInt()
    }

    private fun unshrink() {
        commentsOpenFlag = false
        val lp = pager.layoutParams as FrameLayout.LayoutParams
        lp.width = ViewGroup.LayoutParams.MATCH_PARENT
        lp.height = ViewGroup.LayoutParams.MATCH_PARENT
        lp.gravity = Gravity.NO_GRAVITY
        lp.topMargin = 0
        pager.layoutParams = lp
        if (!chromeHiddenFlag) topBar.visibility = View.VISIBLE
        adapter.syncChrome()
    }

    override fun retryClip() {
        if (adapter.items.isEmpty()) loadFeed()
        else ShortsPlayback.retryCurrent { skipToNext() }
    }

    private fun retry() {
        if (adapter.items.isEmpty()) loadFeed()
        else ShortsPlayback.retryCurrent { skipToNext() }
    }

    /** Reload failed again: skip only if a next clip exists; otherwise stay on ลองอีกครั้ง and fetch more. */
    private fun skipToNext() {
        val i = pager.currentItem
        if (ShortsLogic.skipAfterRetryFail(i, adapter.items.size)) pager.setCurrentItem(i + 1, true)
        else if (footer.visible) pager.setCurrentItem(i + 1, true) // end page: loads and moves on by itself
        else loadMore()
    }

    fun warmExtractor() {
        val head = runCatching {
            ShortsSaved.visible(ShortsSaved.load(), emptySet(), emptySet()).take(ShortsStreamCache.PREFETCH)
        }.getOrDefault(emptyList())
        if (head.isEmpty()) {
            ShortsStreamCache.warm(runCatching { History.recentShorts(1).firstOrNull()?.url }.getOrNull())
            return
        }
        ShortsStreamCache.warm(head[0].url)
        ShortsStreamCache.prefetch(head.drop(1).map { it.url })
        runCatching { ShortsPlayback.prewarm(root.context, head[0]) }
    }

    private fun prefetchInfos() {
        val i = pager.currentItem.coerceAtLeast(0)
        ShortsStreamCache.prefetch(adapter.items.drop(i).take(ShortsStreamCache.PREFETCH).map { it.url })
    }

    private fun bindCurrent() {
        val index = pager.currentItem
        val item = adapter.items.getOrNull(index) ?: return
        ShortsSeen.mark(item.url)
        runCatching { ShortsSaved.save(ShortsSaved.load()) }
        val holder = currentHolder() ?: return
        val nextItem = adapter.items.getOrNull(index + 1)
        val prevItem = adapter.items.getOrNull(index - 1)
        ShortsPlayback.bind(holder.playerView, item, nextItem, prevItem)
        adapter.refresh(item)
        prefetchComments(item)
        startTick()
        startUi()
        syncMute()
    }

    private fun prefetchComments(item: VideoItem) {
        if (commentsCache.containsKey(item.url)) return
        scope.launch {
            val info = withContext(Dispatchers.IO) {
                runCatching { CommentsInfo.getInfo(ServiceList.YouTube, item.url) }.getOrNull()
            } ?: return@launch
            commentsCache[item.url] = info
            adapter.setCommentCount(item.url, info.commentsCount.toLong())
        }
    }

    private fun startUi() {
        uiJob?.cancel()
        val url = adapter.items.getOrNull(pager.currentItem)?.url
        uiJob = scope.launch {
            launch {
                ShortsPlayback.ui.collect { ui ->
                    if (ui.url != null && url != null && ui.url != url) return@collect
                    adapter.syncPlayIcon()
                    adapter.refresh(adapter.items.getOrNull(pager.currentItem) ?: return@collect)
                    applyKeepOn()
                    val started = feedTapAt
                    if (started > 0 && ui.firstFrame && firstFrameAt == 0L) {
                        firstFrameAt = SystemClock.elapsedRealtime() - started
                        ShortsDbg.log("tap-to-first-frame took=${firstFrameAt}ms")
                    }
                    if (started > 0 && ui.playing && playAt == 0L) {
                        playAt = SystemClock.elapsedRealtime() - started
                        ShortsDbg.log("tap-to-play took=${playAt}ms")
                    }
                    if (started > 0 && firstFrameAt > 0L && playAt > 0L) feedTapAt = 0L
                }
            }
            launch {
                ShortsPlayback.clipMeta.collect {
                    adapter.refresh(adapter.items.getOrNull(pager.currentItem) ?: return@collect)
                }
            }
        }
    }

    private fun syncFooter() {
        footer.visible = ShortsAhead.showFooter(adapter.items.size)
        val end = ShortsFeed.endMode(feed) ?: ShortsAhead.End.LOADING
        footer.mode = if (moreJob?.isActive == true && end != ShortsAhead.End.NO_SUBS) ShortsAhead.End.LOADING else end
    }

    /** โหลดใหม่ on the end page / empty screen: rebuild the feed to pick up new uploads. */
    private fun reloadFromEnd() {
        footer.mode = ShortsAhead.End.LOADING
        if (adapter.items.isEmpty()) showChrome(loading = true, error = null, empty = false)
        refreshDiscover(append = adapter.items.isNotEmpty())
    }

    /** No clip to show: follow-channels-first, all-seen + โหลดใหม่, or the load error + retry. */
    private fun showNoClips() {
        when (ShortsFeed.endMode(feed)) {
            ShortsAhead.End.NO_SUBS -> {
                emptyText.text = ShortsAhead.NO_SUBS_TEXT
                emptyReload.visibility = View.GONE
                showChrome(loading = false, error = null, empty = true)
            }
            ShortsAhead.End.DONE -> {
                emptyText.text = ShortsAhead.DONE_TEXT
                emptyReload.visibility = View.VISIBLE
                showChrome(loading = false, error = null, empty = true)
            }
            else -> showChrome(loading = false, error = ShortsFeed.failMessage() ?: ShortsLogic.RETRY_MESSAGE, empty = false)
        }
    }

    private fun onFooter() = ShortsAhead.onFooter(pager.currentItem, adapter.items.size)

    /**
     * Keeps [ShortsAhead.TARGET_AHEAD] clips buffered: loads page after page until enough wait
     * ahead. On the end page it keeps trying (rebuilding an exhausted feed) so a swipe always
     * leads somewhere, then moves on to the first new clip.
     */
    private fun loadMore() {
        val p = feed ?: return
        if (moreJob?.isActive == true) return
        if (!p.hasMore) {
            // every subscribed clip seen (or no subscriptions): the end page says so, โหลดใหม่ re-checks
            syncFooter()
            if (adapter.items.isEmpty()) showNoClips()
            return
        }
        footer.mode = ShortsAhead.End.LOADING
        moreJob = scope.launch {
            var misses = 0
            while (isActive && feed === p && p.hasMore &&
                (onFooter() || ShortsAhead.keepLoading(pager.currentItem, adapter.items.size, true))
            ) {
                val t0 = SystemClock.elapsedRealtime()
                val more = runCatching { p.next() }.getOrDefault(emptyList())
                val have = adapter.items.map { ShortsLogic.clipId(it.url) }.toSet()
                val add = more.filter {
                    val id = ShortsLogic.clipId(it.url)
                    it.url.isNotEmpty() && id !in have && !ShortsSeen.contains(it.url)
                }
                ShortsDbg.log("feed append size=${add.size} pager=${adapter.items.size} took=${SystemClock.elapsedRealtime() - t0}ms")
                if (add.isNotEmpty()) ShortsSaved.save(ShortsSaved.merge(ShortsSaved.load(), add))
                val added = when {
                    add.isEmpty() -> 0
                    adapter.items.isEmpty() -> { load(add, 0, p); add.size }
                    else -> {
                        val endAt = adapter.items.size
                        val wasOnFooter = onFooter()
                        val n = adapter.append(add)
                        syncFooter()
                        if (n > 0 && wasOnFooter) pager.post { pager.setCurrentItem(endAt, false); adapter.markCurrent(endAt); bindCurrent() }
                        prefetchInfos()
                        n
                    }
                }
                if (added > 0) { misses = 0; continue }
                if (++misses < ShortsAhead.MAX_MISSES) { delay(ShortsDiscover.POLL_MS); continue }
                if (onFooter()) {
                    // stuck on the end page: start a fresh feed rather than leave it spinning forever
                    moreJob = null
                    refreshDiscover(append = true)
                }
                break
            }
            if (adapter.items.isEmpty() && feed === p) showNoClips()
            pager.post { syncFooter() }
        }
    }

    private fun startTick() {
        tick?.cancel()
        tick = scope.launch {
            while (true) {
                val p = ShortsPlayback.currentPlayer()
                if (p != null && ProgressTick.shouldTick(p.isPlaying, p.playbackState)) adapter.tickProgress()
                kotlinx.coroutines.delay(ProgressTick.INTERVAL_MS)
            }
        }
    }

    private fun applyKeepOn() {
        val p = ShortsPlayback.currentPlayer()
        val on = p != null && ScreenAwake.shouldKeepOn(p.playWhenReady, p.playbackState, false, p.playerError != null)
        val w = window ?: return
        if (on) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun applyStatusBars(light: Boolean) {
        val w = window ?: return
        if (lightBarsWas == null) {
            lightBarsWas = WindowInsetsControllerCompat(w, w.decorView).isAppearanceLightStatusBars
        }
        WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightStatusBars =
            if (light) (lightBarsWas ?: true) else false
    }

    private fun syncMute() {
        muteBtn.setImageResource(if (ShortsPlayback.muted) R.drawable.ic_volume_off else R.drawable.ic_volume_up)
        muteBtn.contentDescription = if (ShortsPlayback.muted) "เปิดเสียง" else "ปิดเสียง"
    }

    private fun currentHolder(): ShortsPagerAdapter.Holder? {
        val rv = pager.getChildAt(0) as? RecyclerView ?: return null
        return rv.findViewHolderForAdapterPosition(pager.currentItem) as? ShortsPagerAdapter.Holder
    }

    private fun showChrome(loading: Boolean, error: String?, empty: Boolean) {
        progress.visibility = if (loading) View.VISIBLE else View.GONE
        errorBox.visibility = if (error != null) View.VISIBLE else View.GONE
        errorText.text = error ?: ShortsLogic.ERROR_MESSAGE
        emptyBox.visibility = if (empty) View.VISIBLE else View.GONE
        pager.visibility = if (!loading && error == null && !empty) View.VISIBLE else View.GONE
        topBar.visibility = if (!loading && error == null && !empty && !chromeHiddenFlag) View.VISIBLE else View.GONE
    }
}
