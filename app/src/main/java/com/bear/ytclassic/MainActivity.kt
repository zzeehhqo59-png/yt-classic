package com.bear.ytclassic

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : YtActivity() {
    private val tabs = TabChrome(R.id.nav_shorts, R.id.nav_library)
    private val shortsTabOn get() = tabs.tabId == R.id.nav_shorts

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        edgeToEdge(lightBars = true)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).padForSystemBars(top = { !shortsTabOn })
        findViewById<ImageButton>(R.id.btnSearch).setOnClickListener {
            startActivity(Intent(this, SearchActivity::class.java))
        }
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        attachPlayerUi()
        val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
        applyShortsTab(nav)
        nav.setOnItemSelectedListener { show(it.itemId); true }
        nav.setOnItemReselectedListener { reselect(it.itemId) }
        if (savedInstanceState == null) show(R.id.nav_home)
        else applyChrome(nav.selectedItemId)
        handleTab(intent)
        handlePlayDownload(intent)
        WatchNav.consumeIntent(this, intent)
        if (savedInstanceState == null) SharedLinks.consume(this, intent)
        applyTabOrientation()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { Subs.warm() } }
            val n = Subs.importOldAppOnce(applicationContext)
            if (n != null && n > 0) Toast.makeText(this@MainActivity, "นำเข้าช่องที่ติดตามจากแอปเดิมแล้ว $n ช่อง", Toast.LENGTH_LONG).show()
        }
    }

    /** After process death the nav selection is restored only now (onCreate saw the default tab). */
    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        val id = findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId
        if (id == R.id.nav_shorts && Prefs.showShortsTab) show(id) else applyChrome(id)
    }

    override fun onResume() {
        super.onResume()
        applyShortsTab(findViewById(R.id.bottomNav))
        applyTabOrientation()
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleTab(intent); handlePlayDownload(intent); WatchNav.consumeIntent(this, intent); SharedLinks.consume(this, intent); applyTabOrientation() }

    private fun applyShortsTab(nav: BottomNavigationView) {
        nav.menu.findItem(R.id.nav_shorts)?.isVisible = Prefs.showShortsTab
        if (!Prefs.showShortsTab && nav.selectedItemId == R.id.nav_shorts) nav.selectedItemId = R.id.nav_home
    }

    /** Tap the selected tab again: Home, การติดตาม and คุณ go back to the top (6.3.7). Shorts keeps its clip. */
    private fun reselect(id: Int) {
        val fm = supportFragmentManager
        when (id) {
            R.id.nav_home -> (fm.findFragmentByTag("home") as? HomeFragment)?.scrollTop()
            R.id.nav_subs -> (fm.findFragmentByTag("subs") as? SubsFragment)?.scrollTop()
            R.id.nav_library -> (fm.findFragmentByTag("library") as? LibraryFragment)?.scrollTop()
        }
    }

    /** Done-notification tap plays the file; failures land on การดาวน์โหลด. */
    private fun handlePlayDownload(i: Intent?) {
        val id = i?.getLongExtra("playDownloadId", -1L) ?: -1L
        if (id <= 0L) return
        i?.removeExtra("playDownloadId")
        val d = Downloads.get(id)
        if (d == null) { Toast.makeText(this, "ไม่พบรายการดาวน์โหลด", Toast.LENGTH_SHORT).show(); return }
        openDownloaded(d)
    }

    /** Download notifications open คลังวิดีโอ. ShortsActivity bottom nav switches tabs the same way. */
    private fun handleTab(i: Intent?) {
        val tab = i?.getStringExtra("tab") ?: return
        val id = when (tab) {
            "library" -> R.id.nav_library
            "shorts" -> R.id.nav_shorts
            "subs" -> R.id.nav_subs
            "home" -> R.id.nav_home
            else -> return
        }
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = id
    }

    /** Open a pending [ShortsSession] in the Shorts tab (same chrome as tapping the tab). */
    fun openShortsInTab() {
        val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
        if (nav.selectedItemId == R.id.nav_shorts) {
            supportFragmentManager.executePendingTransactions()
            (supportFragmentManager.findFragmentByTag("shorts") as? ShortsFragment)?.openFromNav()
        } else {
            nav.selectedItemId = R.id.nav_shorts
        }
    }

    private fun show(id: Int) {
        val tag = when (id) { R.id.nav_shorts -> "shorts"; R.id.nav_subs -> "subs"; R.id.nav_library -> "library"; else -> "home" }
        val fm = supportFragmentManager
        fm.executePendingTransactions()   // a just-added tab (e.g. home on a cold start from a notification) must be hidden too
        val tx = fm.beginTransaction()
        fm.fragments.forEach { tx.hide(it) }
        val existing = fm.findFragmentByTag(tag)
        if (existing != null) tx.show(existing) else tx.add(R.id.container, when (tag) {
            "shorts" -> ShortsFragment()
            "subs" -> SubsFragment()
            "library" -> LibraryFragment()
            else -> HomeFragment()
        }, tag)
        tx.commit()
        if (tag == "shorts") {
            fm.executePendingTransactions()
            (fm.findFragmentByTag("shorts") as? ShortsFragment)?.openFromNav()
        }
        applyChrome(id, exitWatchFullscreen = true)
    }

    fun isShortsTabVisible(): Boolean = tabs.shortsVisible(Prefs.showShortsTab)

    /** Lock or restore orientation from the current tab + WatchLayer state (and after a config/process restart). */
    fun applyTabOrientation(exitWatchFullscreen: Boolean = false) {
        val shorts = isShortsTabVisible()
        val layer = WatchLayer.of(this)
        if (layer != null) layer.syncOrientation(
            fullscreen = if (exitWatchFullscreen && shorts) false else null,
            leavingLandscape = exitWatchFullscreen && shorts,
        ) else {
            requestedOrientation = tabs.orientation(Prefs.showShortsTab)
        }
    }

    /** Shorts tab: hide the main app bar. Settings gear only on the คุณ tab; other tabs keep search. */
    private fun applyChrome(id: Int, exitWatchFullscreen: Boolean = false) {
        val c = tabs.select(id)
        findViewById<View>(R.id.topBar).visibility = if (c.topBar) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnSettings).visibility = if (c.gear) View.VISIBLE else View.GONE
        findViewById<View>(R.id.root).requestApplyInsets()
        applyTabOrientation(exitWatchFullscreen = exitWatchFullscreen && c.shorts)
    }
}

/** Play a finished download offline in the app player. */
fun android.content.Context.openDownloaded(d: Downloads.Dl) {
    val size = DeviceSave.sizeOf(this, d.file)
    if (size < 0L || DlLogic.isTiny(size) || DlLogic.needsRedownload(d.status, d.total, d.error)) {
        Toast.makeText(this, "ไฟล์ไม่สมบูรณ์ หรือไม่พบไฟล์ที่ดาวน์โหลดไว้", Toast.LENGTH_SHORT).show()
        return
    }
    val uri = DeviceSave.playUri(d.file) ?: return
    WatchNav.open(this, d.video(), uri = uri)
}

fun android.content.Context.openVideo(v: VideoItem, expandFrom: Float = -1f) {
    if (v.isShortClip()) ShortsNav.open(this, listOf(v), 0)
    else WatchNav.open(this, v, expandFrom = expandFrom)
}

class HomeFragment : Fragment() {
    private lateinit var adapter: VideoAdapter
    private lateinit var list: RecyclerView
    private var pager: Pager? = null
    private var job: Job? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View =
        inflater.inflate(R.layout.fragment_list, container, false)

    override fun onViewCreated(view: View, s: Bundle?) {
        list = view.findViewById(R.id.feed_list)
        val hide = HomeHide(this) { adapter }
        adapter = VideoAdapter(true, onMore = { anchor, v -> hide.menu(anchor, v) }, showNew = true, newsBadge = true) { requireContext().openVideo(it) }
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter
        list.onNearEnd { loadMore() }
        val refresh = view.findViewById<SwipeRefreshLayout>(R.id.refresh)
        refresh.setColorSchemeColors(0xFFFF0000.toInt())
        refresh.setOnRefreshListener { reload(view, fromSwipe = true) }
        view.findViewById<View>(R.id.btnRetry).setOnClickListener { reload(view) }
        view.findViewById<View>(R.id.btnEmptySearch).setOnClickListener { startActivity(Intent(requireContext(), SearchActivity::class.java)) }
        reload(view)
    }

    override fun onResume() { super.onResume(); if (::adapter.isInitialized) adapter.refreshProgress(); recheckEmpty() }
    override fun onHiddenChanged(hidden: Boolean) { if (!hidden && ::adapter.isInitialized) { adapter.refreshProgress(); recheckEmpty() } }

    /** New user: no history and no subscriptions yet. */
    private fun isNewUser() = History.count() == 0 && Subs.count() == 0
    private var emptyShown = false
    /** Leave the "ลองค้นหา" card as soon as there is something to recommend from. */
    private fun recheckEmpty() { val v = view ?: return; if (emptyShown && !isNewUser()) reload(v) }

    fun scrollTop() { if (::list.isInitialized) list.scrollToTopFast() }

    private fun reload(view: View, fromSwipe: Boolean = false) {
        job?.cancel()
        val progress = view.findViewById<View>(R.id.progress)
        val errorBox = view.findViewById<View>(R.id.errorBox)
        val refresh = view.findViewById<SwipeRefreshLayout>(R.id.refresh)
        errorBox.visibility = View.GONE
        emptyShown = isNewUser()
        view.findViewById<View>(R.id.emptyCard).visibility = if (emptyShown) View.VISIBLE else View.GONE
        if (emptyShown) { adapter.set(emptyList()); refresh.isRefreshing = false; progress.visibility = View.GONE; return }
        if (!fromSwipe) progress.visibility = View.VISIBLE
        job = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val p = Recommender.homePager(requireContext().applicationContext, force = fromSwipe)
                pager = p
                val items = p.next()
                adapter.set(items)
                if (items.isEmpty()) throw IllegalStateException("empty")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Throwable) {
                ProblemLog.failure(ProblemLogFormat.KIND_LOAD, "หน้าแรก: โหลดฟีด", e)
                if (adapter.items.isEmpty()) {
                    view.findViewById<TextView>(R.id.errorText).text = Errors.list(e)
                    errorBox.visibility = View.VISIBLE
                }
            } finally {
                progress.visibility = View.GONE
                refresh.isRefreshing = false
            }
        }
    }

    private fun loadMore() {
        val p = pager ?: return
        if (job?.isActive == true || !p.hasMore) return
        adapter.loadingMore = true
        job = viewLifecycleOwner.lifecycleScope.launch {
            try { val more = p.next(); adapter.loadingMore = false; adapter.add(more) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Throwable) { android.util.Log.w("HomeFragment", "next page failed", e) }
            finally { adapter.loadingMore = false }
        }
    }
}

