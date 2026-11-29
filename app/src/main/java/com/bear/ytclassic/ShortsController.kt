package com.bear.ytclassic

import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.exoplayer2.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Wires the vertical Shorts pager, shared player, load-more, and empty/error chrome. */
class ShortsController(
    private val root: View,
    private val scope: CoroutineScope,
) {
    private val pager: ViewPager2 = root.findViewById(R.id.shortsPager)
    private val progress: View = root.findViewById(R.id.progress)
    private val errorBox: View = root.findViewById(R.id.errorBox)
    private val errorText: TextView = root.findViewById(R.id.errorText)
    private val emptyBox: View = root.findViewById(R.id.emptyBox)
    private val emptyText: TextView = root.findViewById(R.id.emptyText)
    private val adapter = ShortsPagerAdapter { loadMore() }
    private var feed: Pager? = null
    private var moreJob: Job? = null
    private var tick: Job? = null
    private var window: android.view.Window? = null

    init {
        pager.orientation = ViewPager2.ORIENTATION_VERTICAL
        pager.offscreenPageLimit = 1
        pager.adapter = adapter
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                adapter.markCurrent(position)
                bindCurrent()
            }
        })
        root.findViewById<View>(R.id.btnRetry).setOnClickListener { retry() }
        emptyText.text = ShortsLogic.EMPTY_MESSAGE
    }

    fun attachWindow(w: android.view.Window) { window = w }

    fun load(items: List<VideoItem>, index: Int, pagerSrc: Pager?) {
        feed = pagerSrc
        showChrome(loading = false, error = null, empty = items.isEmpty())
        if (items.isEmpty()) return
        adapter.set(items, index)
        pager.setCurrentItem(index, false)
        pager.post { bindCurrent() }
    }

    fun loadFeed() {
        showChrome(loading = true, error = null, empty = false)
        scope.launch {
            try {
                val p = ShortsFeed.create()
                val first = if (p.hasMore) p.next() else emptyList()
                feed = p
                if (first.isEmpty()) showChrome(loading = false, error = null, empty = true)
                else load(first, 0, p)
            } catch (e: Throwable) {
                showChrome(loading = false, error = Errors.list(e), empty = false)
            }
        }
    }

    fun onResume() {
        ShortsPlayback.onHostResumed()
        bindCurrent()
        startTick()
        applyKeepOn()
    }

    fun onPause() {
        tick?.cancel()
        ShortsPlayback.onHostPaused()
        window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun release() {
        tick?.cancel()
        uiJob?.cancel()
        moreJob?.cancel()
        currentHolder()?.playerView?.let { ShortsPlayback.unbind(it) }
    }

    private fun retry() {
        if (adapter.items.isEmpty()) loadFeed() else bindCurrent()
    }

    private fun bindCurrent() {
        val index = pager.currentItem
        val item = adapter.items.getOrNull(index) ?: return
        ShortsSeen.mark(item.url)
        val holder = currentHolder() ?: return
        val nextItem = adapter.items.getOrNull(index + 1)
        ShortsPlayback.bind(holder.playerView, item, nextItem)
        holder.refreshLike()
        startTick()
        startUi()
    }

    private var uiJob: Job? = null

    private fun startUi() {
        uiJob?.cancel()
        val url = adapter.items.getOrNull(pager.currentItem)?.url
        uiJob = scope.launch {
            ShortsPlayback.ui.collect { ui ->
                if (ui.url != null && url != null && ui.url != url) return@collect
                val h = currentHolder() ?: return@collect
                h.onCurrent(ui.playing, ui.loading, ui.error)
                applyKeepOn()
            }
        }
    }

    private fun loadMore() {
        val p = feed ?: return
        if (!p.hasMore || moreJob?.isActive == true) return
        moreJob = scope.launch {
            val more = runCatching { p.next() }.getOrDefault(emptyList())
            if (more.isNotEmpty()) adapter.append(more)
        }
    }

    private fun startTick() {
        tick?.cancel()
        tick = scope.launch {
            while (true) {
                val p = ShortsPlayback.currentPlayer()
                val h = currentHolder()
                if (p != null && h != null && ProgressTick.shouldTick(p.isPlaying, p.playbackState)) {
                    val dur = p.duration
                    val pos = p.currentPosition
                    h.progress.max = 1000
                    h.progress.progress = if (dur > 0) ((pos * 1000L) / dur).toInt().coerceIn(0, 1000) else 0
                }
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
    }
}
