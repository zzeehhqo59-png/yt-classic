package com.bear.ytclassic

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

/** FAB, sticky chips, and the queue sheet that sits under the player. */
class WatchQueueUi(
    private val a: AppCompatActivity,
    private val root: View,
    private val list: RecyclerView,
    private val playerBox: View,
    private val related: VideoAdapter,
) {
    private val sticky: View = root.findViewById(R.id.stickyChips)
    private val fab: ImageButton = root.findViewById(R.id.btnQueueFab)
    private val panel: View = root.findViewById(R.id.queuePanel)
    private val title: TextView = panel.findViewById(R.id.queueTitle)
    private val btnRepeat: ImageButton = panel.findViewById(R.id.btnRepeat)
    private val btnShuffle: ImageButton = panel.findViewById(R.id.btnShuffle)
    private val queueList: RecyclerView = panel.findViewById(R.id.queueList)
    private var playerH = 0
    private var land = false
    private var inPip = false
    private var collapse = 0f
    private var relatedItems: List<VideoItem> = emptyList()
    private var forYou: List<VideoItem> = emptyList()
    private var chip = 0 // 0 ทั้งหมด / 1 ที่เกี่ยวข้อง / 2 สำหรับคุณ
    private val hideFab = Runnable { /* shown when idle */ }
    private val showFab = Runnable { applyFab() }
    private val adapter = QueueAdapter(
        onPlay = { i -> PlayQueue.playAt(i)?.let { a.openVideo(it) } },
        onRemove = { i -> PlayQueue.removeAt(i) },
        onPlayNext = { v -> a.queuePlayNext(v) },
        onAdd = { v -> a.queueAdd(v) },
        onRate = { v, value ->
            Toast.makeText(a, WatchViewModel().rate(v, value), Toast.LENGTH_SHORT).show()
        },
        onDrag = { h -> helper.startDrag(h) },
    )
    private var dragging = false
    private lateinit var helper: ItemTouchHelper

    fun setup() {
        helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun isLongPressDragEnabled() = false
            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                val src = from.bindingAdapterPosition
                val dest = target.bindingAdapterPosition
                if (!adapter.isQueueRow(src) || !adapter.isQueueRow(dest)) return false
                PlayQueue.move(src, dest, publishChange = false)
                adapter.moveRow(src, dest)
                return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) {}
            override fun canDropOver(rv: RecyclerView, current: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) =
                adapter.isQueueRow(target.bindingAdapterPosition)
            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                dragging = actionState == ItemTouchHelper.ACTION_STATE_DRAG
                super.onSelectedChanged(viewHolder, actionState)
            }
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                dragging = false
                PlayQueue.publish()
                renderSheet(PlayQueue.snapshot)
            }
        })
        fab.setColorFilter(ContextCompat.getColor(a, R.color.text1))
        fab.setOnClickListener { showQueueSheet() }
        panel.findViewById<View>(R.id.btnQueueClose).setOnClickListener { hideSheet() }
        panel.findViewById<View>(R.id.btnQueueMore).setOnClickListener { showSheetMenu(it) }
        btnRepeat.setOnClickListener { PlayQueue.toggleRepeat(); paintToggles() }
        btnShuffle.setOnClickListener { PlayQueue.toggleShuffle(); paintToggles() }
        queueList.layoutManager = LinearLayoutManager(a)
        queueList.adapter = adapter
        helper.attachToRecyclerView(queueList)
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                fab.removeCallbacks(showFab)
                if (state == RecyclerView.SCROLL_STATE_IDLE) fab.postDelayed(showFab, 400)
                else if (panel.visibility != View.VISIBLE) fab.animate().cancel().also { fab.visibility = View.INVISIBLE }
                updateSticky()
            }
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) = updateSticky()
        })
        list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(v: View) { bindHeaderChips(v.findViewById(R.id.headerChips)) }
            override fun onChildViewDetachedFromWindow(v: View) {}
        })
        bindChipBar(sticky.findViewById(R.id.chipRow))
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                PlayQueue.changes.collect { snap ->
                    if (!dragging) renderSheet(snap)
                    applyFab()
                }
            }
        }
    }

    fun layout(playerH: Int, land: Boolean, inPip: Boolean) {
        this.playerH = playerH
        this.land = land
        this.inPip = inPip
        val lp = sticky.layoutParams as FrameLayout.LayoutParams
        lp.topMargin = playerH
        sticky.layoutParams = lp
        val qp = panel.layoutParams as FrameLayout.LayoutParams
        qp.topMargin = playerH
        panel.layoutParams = qp
        if (land || inPip) {
            sticky.visibility = View.GONE
            hideSheet()
        }
        applyFab()
        updateSticky()
    }

    fun setCollapse(p: Float) {
        collapse = p
        val vis = if (p > 0.05f) View.GONE else View.VISIBLE
        if (p > 0.05f) {
            sticky.visibility = View.GONE
            if (panel.visibility == View.VISIBLE) panel.visibility = View.GONE
            fab.visibility = View.GONE
        } else {
            applyFab(); updateSticky()
        }
        panel.alpha = 1f - p
    }

    fun setRelated(items: List<VideoItem>) {
        relatedItems = items
        if (chip != 2) showChipList()
        renderSheet(PlayQueue.snapshot)
        bindAllChipBars()
    }

    fun refreshForYou() {
        forYou = Recommender.cached().filter { PlayQueue.isPlayable(it) && it.url != Playback.state.value.item?.url }
        bindAllChipBars()
        if (chip == 2) showChipList()
    }

    fun showQueueSheet(): Boolean {
        if (land || inPip || collapse > 0.05f) return false
        if (!PlayQueue.active) {
            Toast.makeText(a, "คิวว่าง", Toast.LENGTH_SHORT).show()
            return true
        }
        panel.visibility = View.VISIBLE
        fab.visibility = View.GONE
        renderSheet(PlayQueue.snapshot)
        return true
    }

    fun hideSheet() { panel.visibility = View.GONE; applyFab() }
    fun isSheetOpen() = panel.visibility == View.VISIBLE
    fun hide() { hideSheet(); fab.visibility = View.GONE; sticky.visibility = View.GONE }

    private fun renderSheet(snap: PlayQueue.Snap) {
        title.text = snap.header()
        val recs = relatedItems
        adapter.set(snap.items, snap.index, recs)
        paintToggles()
        if (snap.items.isEmpty() && panel.visibility == View.VISIBLE) hideSheet()
    }

    private fun paintToggles() {
        val on = ContextCompat.getColor(a, R.color.rated)
        val off = ContextCompat.getColor(a, R.color.text2)
        btnRepeat.setColorFilter(if (PlayQueue.repeat) on else off)
        btnShuffle.setColorFilter(if (PlayQueue.shuffled) on else off)
    }

    private fun showSheetMenu(anchor: View) {
        val m = PopupMenu(a, anchor)
        m.menu.add(0, 1, 1, "ล้างคิว")
        m.setOnMenuItemClickListener { PlayQueue.clearUpcoming(); true }
        m.show()
    }

    private fun applyFab() {
        val show = PlayQueue.shouldShowFab() && !land && !inPip && collapse <= 0.05f && panel.visibility != View.VISIBLE
        fab.visibility = if (show) View.VISIBLE else View.GONE
        if (show) fab.alpha = 1f
    }

    private fun updateSticky() {
        if (land || inPip || collapse > 0.05f) { sticky.visibility = View.GONE; return }
        val header = list.findViewById<View>(R.id.headerChips)
        val pin = if (header != null) {
            val t = IntArray(2); val p = IntArray(2)
            header.getLocationOnScreen(t); playerBox.getLocationOnScreen(p)
            t[1] <= p[1] + playerBox.height
        } else {
            val title: View? = list.findViewById(R.id.wTitle) ?: list.findViewById(R.id.titleRow)
            if (title == null) list.computeVerticalScrollOffset() > 24 else {
                val t = IntArray(2); val p = IntArray(2)
                title.getLocationOnScreen(t); playerBox.getLocationOnScreen(p)
                t[1] + title.height <= p[1] + playerBox.height
            }
        }
        sticky.visibility = if (pin) View.VISIBLE else View.GONE
        header?.visibility = if (pin) View.INVISIBLE else View.VISIBLE
        bindHeaderChips(header)
    }

    private fun bindAllChipBars() {
        bindChipBar(sticky.findViewById(R.id.chipRow))
        bindHeaderChips(list.findViewById(R.id.headerChips))
    }

    private fun bindHeaderChips(bar: View?) {
        val row = bar?.findViewById<LinearLayout>(R.id.chipRow) ?: bar as? LinearLayout
        if (row != null) bindChipBar(row)
    }

    private fun bindChipBar(row: LinearLayout?) {
        if (row == null) return
        val labels = ArrayList<Pair<Int, String>>()
        labels.add(0 to "ทั้งหมด")
        labels.add(1 to "วิดีโอที่เกี่ยวข้อง")
        if (forYou.isNotEmpty()) labels.add(2 to "สำหรับคุณ")
        if (chip == 2 && forYou.isEmpty()) chip = 0
        row.removeAllViews()
        val d = a.resources.displayMetrics.density
        for ((id, label) in labels) {
            val on = id == chip
            val tv = TextView(a).apply {
                text = label
                textSize = 13f
                setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
                setTextColor(ContextCompat.getColor(a, if (on) R.color.bg else R.color.text1))
                setBackgroundResource(if (on) R.drawable.bg_chip_on else R.drawable.bg_capsule)
                setOnClickListener { chip = id; showChipList(); bindAllChipBars() }
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = (8 * d).toInt()
            lp.gravity = Gravity.CENTER_VERTICAL
            row.addView(tv, lp)
        }
    }

    private fun showChipList() {
        val data = if (chip == 2) forYou else relatedItems
        related.set(data)
        related.refreshProgress()
    }
}
