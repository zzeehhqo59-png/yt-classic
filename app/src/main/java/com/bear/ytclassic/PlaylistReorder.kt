package com.bear.ytclassic

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import coil3.load

/** 6.3.9 "เรียงลำดับ" in a local playlist: drag the ≡ handle (no long-press), saved after each drop. */
class PlaylistReorder(private val list: RecyclerView, private val onSave: (List<String>) -> Unit) {
    private val adapter = Rows()
    private val helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
        override fun isLongPressDragEnabled() = false
        override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val src = from.bindingAdapterPosition; val dest = target.bindingAdapterPosition
            if (src < 0 || dest < 0) return false
            adapter.items = PlaylistOrder.move(adapter.items, src, dest)
            adapter.notifyItemMoved(src, dest)
            moved = true
            return true
        }
        override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) {}
        override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
            super.clearView(rv, vh)
            if (moved) { moved = false; onSave(adapter.items.map { it.url }) }
        }
    })
    private var moved = false
    private var oldAdapter: RecyclerView.Adapter<*>? = null
    val active get() = oldAdapter != null

    fun start(items: List<VideoItem>) {
        if (active) return
        oldAdapter = list.adapter
        adapter.items = items
        list.adapter = adapter
        helper.attachToRecyclerView(list)
    }

    fun stop() {
        val old = oldAdapter ?: return
        helper.attachToRecyclerView(null)
        list.adapter = old
        oldAdapter = null
    }

    private inner class Rows : RecyclerView.Adapter<Rows.VH>() {
        var items: List<VideoItem> = emptyList()
            @SuppressLint("NotifyDataSetChanged") set(v) { val same = field.size == v.size; field = v; if (!same) notifyDataSetChanged() }

        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_queue, parent, false))
        override fun onBindViewHolder(h: VH, position: Int) = h.bind(items[position])

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            private val thumb: ImageView = v.findViewById(R.id.thumb)
            private val title: TextView = v.findViewById(R.id.title)
            private val channel: TextView = v.findViewById(R.id.channel)
            private val duration: TextView = v.findViewById(R.id.duration)
            init {
                v.findViewById<View>(R.id.more).visibility = View.GONE
                v.findViewById<View>(R.id.btnAdd).visibility = View.GONE
                v.findViewById<View>(R.id.rateRow).visibility = View.GONE
                @SuppressLint("ClickableViewAccessibility")
                v.findViewById<View>(R.id.drag).setOnTouchListener { _, ev ->
                    if (ev.actionMasked == MotionEvent.ACTION_DOWN) helper.startDrag(this)
                    false
                }
            }
            fun bind(item: VideoItem) {
                title.text = item.title
                channel.text = item.channel
                if (thumb.tag != item.thumb) { thumb.tag = item.thumb; thumb.load(item.thumb) }
                duration.text = if (item.durationSec > 0) Fmt.duration(item.durationSec) else ""
                duration.visibility = if (item.durationSec > 0) View.VISIBLE else View.GONE
                itemView.alpha = if (item.unavailable) 0.5f else 1f
            }
        }
    }
}

/** 6.3.9 pure helpers for local lists. */
object PlaylistTools {
    /** "ดูแล้ว" = the red bar is full (15 s or less left, D16). */
    fun watched(items: List<VideoItem>, progress: Map<String, Int>) = items.filter { (progress[it.url] ?: 0) >= 1000 }
}
