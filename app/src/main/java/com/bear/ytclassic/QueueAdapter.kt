package com.bear.ytclassic

import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import coil3.load

/** Queue rows + a "วิดีโอที่แนะนำ" section with + to append. */
class QueueAdapter(
    private val onPlay: (Int) -> Unit,
    private val onRemove: (Int) -> Unit,
    private val onPlayNext: (VideoItem) -> Unit,
    private val onAdd: (VideoItem) -> Unit,
    private val onRate: (VideoItem, Int) -> Unit,
    private val onDrag: (RecyclerView.ViewHolder) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    companion object {
        private const val ROW = 0
        private const val SECTION = 1
        private const val REC = 2
    }

    private var items: List<VideoItem> = emptyList()
    private var current = -1
    private var recs: List<VideoItem> = emptyList()

    fun set(items: List<VideoItem>, current: Int, recs: List<VideoItem>) {
        this.items = items
        this.current = current
        val queued = items.map { it.url }.toHashSet()
        this.recs = recs.filter { it.url !in queued && PlayQueue.isPlayable(it) }
        notifyDataSetChanged()
    }

    val queueCount get() = items.size
    fun isQueueRow(pos: Int) = pos in items.indices

    fun moveRow(from: Int, to: Int) {
        if (from !in items.indices || to !in items.indices) return
        val m = items.toMutableList()
        val v = m.removeAt(from)
        m.add(to, v)
        current = when {
            current == from -> to
            from < current && to >= current -> current - 1
            from > current && to <= current -> current + 1
            else -> current
        }
        items = m
        notifyItemMoved(from, to)
    }

    override fun getItemCount() = items.size + if (recs.isEmpty()) 0 else 1 + recs.size
    override fun getItemViewType(position: Int) = when {
        position < items.size -> ROW
        position == items.size -> SECTION
        else -> REC
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        return if (viewType == SECTION) Section(inf.inflate(R.layout.item_queue_section, parent, false))
        else Row(inf.inflate(R.layout.item_queue, parent, false))
    }

    override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
        when (h) {
            is Section -> Unit
            is Row -> {
                val rec = getItemViewType(position) == REC
                val v = if (rec) recs[position - items.size - 1] else items[position]
                h.bind(v, rec, !rec && position == current, position)
            }
        }
    }

    private inner class Section(v: View) : RecyclerView.ViewHolder(v)

    private inner class Row(v: View) : RecyclerView.ViewHolder(v) {
        private val drag: View = v.findViewById(R.id.drag)
        private val thumb: ImageView = v.findViewById(R.id.thumb)
        private val duration: TextView = v.findViewById(R.id.duration)
        private val title: TextView = v.findViewById(R.id.title)
        private val channel: TextView = v.findViewById(R.id.channel)
        private val rateRow: View = v.findViewById(R.id.rateRow)
        private val btnLike: ImageView = v.findViewById(R.id.btnLike)
        private val btnDislike: ImageView = v.findViewById(R.id.btnDislike)
        private val btnAdd: View = v.findViewById(R.id.btnAdd)
        private val more: View = v.findViewById(R.id.more)

        fun bind(item: VideoItem, rec: Boolean, playing: Boolean, pos: Int) {
            title.text = item.title
            channel.text = item.channel
            if (thumb.tag != item.thumb) { thumb.tag = item.thumb; thumb.load(item.thumb) }
            duration.text = if (item.durationSec > 0) Fmt.duration(item.durationSec) else ""
            duration.visibility = if (item.durationSec > 0) View.VISIBLE else View.GONE
            itemView.setBackgroundResource(if (playing) R.drawable.bg_queue_current else 0)
            drag.visibility = if (rec) View.INVISIBLE else View.VISIBLE
            btnAdd.visibility = if (rec) View.VISIBLE else View.GONE
            more.visibility = if (rec) View.GONE else View.VISIBLE
            rateRow.visibility = if (playing) View.VISIBLE else View.GONE
            if (playing) {
                val r = Likes.state(item.url)
                btnLike.setColorFilter(rateColor(itemView.context, r == Likes.LIKE, R.color.text1))
                btnDislike.setColorFilter(rateColor(itemView.context, r == Likes.DISLIKE, R.color.text1))
                btnLike.setOnClickListener { onRate(item, Likes.LIKE); notifyItemChanged(pos) }
                btnDislike.setOnClickListener { onRate(item, Likes.DISLIKE); notifyItemChanged(pos) }
            }
            if (rec) {
                itemView.setOnClickListener { onAdd(item) }
                btnAdd.setOnClickListener { onAdd(item) }
                drag.setOnTouchListener(null)
            } else {
                itemView.setOnClickListener { if (!playing) onPlay(pos) }
                more.setOnClickListener { showRowMenu(it, pos, item) }
                drag.setOnTouchListener { _, ev ->
                    if (ev.actionMasked == MotionEvent.ACTION_DOWN) onDrag(this)
                    false
                }
            }
        }

        private fun showRowMenu(anchor: View, pos: Int, item: VideoItem) {
            val m = PopupMenu(anchor.context, anchor)
            m.menu.add(0, 1, 1, "เล่นถัดไป")
            m.menu.add(0, 2, 2, "ลบออกจากคิว")
            m.setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> onPlayNext(item)
                    2 -> onRemove(pos)
                }
                true
            }
            m.show()
        }
    }
}
