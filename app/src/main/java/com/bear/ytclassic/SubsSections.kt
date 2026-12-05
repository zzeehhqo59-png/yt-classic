package com.bear.ytclassic

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.load

/** การติดตาม feed sections (6.3.7): live-now cards, the เกี่ยวข้องที่สุด row and section titles. */
private fun View.roundClip() { outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true }

/** Live-now cards (new-YT style). Viewers are shown only when the page gave a count. */
class LiveCardAdapter(private val onClick: (VideoItem) -> Unit) : RecyclerView.Adapter<LiveCardAdapter.VH>() {
    private val items = ArrayList<VideoItem>()

    @android.annotation.SuppressLint("NotifyDataSetChanged")
    fun set(list: List<VideoItem>) { items.clear(); items.addAll(list); notifyDataSetChanged() }

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_live_card, parent, false))

    override fun onBindViewHolder(h: VH, position: Int) {
        val v = items[position]
        h.panel.roundClip()
        h.thumb.load(v.thumb)
        h.title.text = v.title
        h.channel.text = v.channel
        h.avatar.loadAvatar(v.avatar)
        val viewers = SubsFeedOrder.viewersLabel(v)
        h.viewers.text = viewers.orEmpty()
        h.viewers.visibility = if (viewers == null) View.GONE else View.VISIBLE
        h.panel.setOnClickListener { onClick(v) }
        h.avatar.setOnClickListener { VideoClicks.channelUrl(v)?.let { u -> it.context.openChannel(u, v.channel, v.avatar) } }
        h.save.setOnClickListener { it.context.saveToPlaylist(v) }
        h.more.setOnClickListener { it.showVideoMenu(v) }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val panel: View = v.findViewById(R.id.livePanel)
        val thumb: ImageView = v.findViewById(R.id.thumb)
        val title: TextView = v.findViewById(R.id.title)
        val channel: TextView = v.findViewById(R.id.channel)
        val viewers: TextView = v.findViewById(R.id.viewers)
        val avatar: ImageView = v.findViewById(R.id.avatar)
        val save: View = v.findViewById(R.id.save)
        val more: View = v.findViewById(R.id.more)
    }
}

/** One bold section title, shown while [visible]. */
class SectionTitleAdapter(private val text: String) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    var visible = false
        set(v) { if (field != v) { field = v; if (v) notifyItemInserted(0) else notifyItemRemoved(0) } }
    override fun getItemCount() = if (visible) 1 else 0
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        object : RecyclerView.ViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_section_title, parent, false)) {}
    override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) { (h.itemView as TextView).text = text }
}

/** The เกี่ยวข้องที่สุด row: one list item holding a horizontal list of 70%-wide cards. */
class RelevantRowAdapter(
    private val onClick: (VideoItem) -> Unit,
    private val onMore: (View, VideoItem) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private val cards = Cards()
    var progress: Map<String, Int> = emptyMap()
        set(v) { field = v; cards.notifyDataSetChangedSafe() }
    val items: List<VideoItem> get() = cards.items

    fun set(list: List<VideoItem>, shown: Boolean) {
        val was = itemCount
        cards.items.clear(); cards.items.addAll(list); cards.notifyDataSetChangedSafe()
        val now = if (shown && list.isNotEmpty()) 1 else 0
        visibleRows = now
        when {
            was == 0 && now == 1 -> notifyItemInserted(0)
            was == 1 && now == 0 -> notifyItemRemoved(0)
        }
    }

    private var visibleRows = 0
    override fun getItemCount() = visibleRows

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_relevant_row, parent, false)
        v.findViewById<TextView>(R.id.sectionTitle).text = "เกี่ยวข้องที่สุด"
        v.findViewById<RecyclerView>(R.id.relevantList).apply {
            layoutManager = LinearLayoutManager(parent.context, LinearLayoutManager.HORIZONTAL, false)
            adapter = cards
        }
        return object : RecyclerView.ViewHolder(v) {}
    }

    override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {}

    private inner class Cards : RecyclerView.Adapter<Cards.VH>() {
        val items = ArrayList<VideoItem>()

        @android.annotation.SuppressLint("NotifyDataSetChanged")
        fun notifyDataSetChangedSafe() = notifyDataSetChanged()

        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_relevant_card, parent, false)
            // ~70% wide so about a third of the next card peeks
            v.layoutParams = v.layoutParams.apply { width = (parent.resources.displayMetrics.widthPixels * 0.70f).toInt() }
            v.findViewById<View>(R.id.thumbBox).roundClip()
            return VH(v)
        }

        override fun onBindViewHolder(h: VH, position: Int) {
            val v = items[position]
            h.thumb.load(v.thumb)
            h.duration.text = Fmt.duration(v.durationSec)
            h.duration.visibility = if (v.durationSec > 0) View.VISIBLE else View.GONE
            val p = progress[v.url] ?: 0
            h.watched.progress = p
            h.watched.visibility = if (p > 0) View.VISIBLE else View.GONE
            h.title.text = v.title
            h.meta.text = listOf(v.channel, Fmt.views(v.views), Fmt.ageMs(v.uploadedMs, v.age)).filter { it.isNotBlank() }.joinToString(" · ")
            h.itemView.setOnClickListener { onClick(v) }
            h.more.setOnClickListener { onMore(it, v) }
        }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById(R.id.thumb)
            val duration: TextView = v.findViewById(R.id.duration)
            val watched: ProgressBar = v.findViewById(R.id.watched)
            val title: TextView = v.findViewById(R.id.title)
            val meta: TextView = v.findViewById(R.id.meta)
            val more: View = v.findViewById(R.id.more)
        }
    }
}
