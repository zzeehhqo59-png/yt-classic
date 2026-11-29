package com.bear.ytclassic

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.GestureDetector
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.GestureDetectorCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.exoplayer2.ui.StyledPlayerView
import coil3.load
import coil3.request.crossfade

class ShortsPagerAdapter(
    private val onNearEnd: () -> Unit,
) : RecyclerView.Adapter<ShortsPagerAdapter.Holder>() {
    val items = ArrayList<VideoItem>()
    var currentIndex = 0
        private set

    @SuppressLint("NotifyDataSetChanged")
    fun set(list: List<VideoItem>, start: Int) {
        items.clear()
        items.addAll(list)
        currentIndex = start.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        notifyDataSetChanged()
    }

    fun append(more: List<VideoItem>) {
        val fresh = more.filter { n -> items.none { it.url == n.url } }
        if (fresh.isEmpty()) return
        val s = items.size
        items.addAll(fresh)
        notifyItemRangeInserted(s, fresh.size)
    }

    fun markCurrent(index: Int) {
        currentIndex = index
        if (ShortsLogic.shouldLoadMore(index, items.size, true)) onNearEnd()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_shorts_page, parent, false)
        return Holder(v)
    }

    override fun onBindViewHolder(h: Holder, position: Int) = h.bind(items[position])

    override fun onViewRecycled(h: Holder) {
        h.playerView.player = null
    }

    inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val playerView: StyledPlayerView = v.findViewById(R.id.playerView)
        private val thumb: ImageView = v.findViewById(R.id.thumb)
        private val playIcon: ImageView = v.findViewById(R.id.playIcon)
        private val heartAnim: ImageView = v.findViewById(R.id.heartAnim)
        private val title: TextView = v.findViewById(R.id.title)
        private val channel: TextView = v.findViewById(R.id.channel)
        private val btnChannel: ImageView = v.findViewById(R.id.btnChannel)
        private val btnLike: ImageView = v.findViewById(R.id.btnLike)
        private val btnShare: ImageView = v.findViewById(R.id.btnShare)
        private val btnMore: ImageView = v.findViewById(R.id.btnMore)
        val progress: ProgressBar = v.findViewById(R.id.progressLine)
        private val error: TextView = v.findViewById(R.id.errorText)
        private val loading: View = v.findViewById(R.id.loading)
        private var item: VideoItem? = null

        fun bind(v: VideoItem) {
            item = v
            title.text = v.title
            channel.text = v.channel
            thumb.visibility = View.VISIBLE
            if (thumb.tag != v.thumb) {
                thumb.tag = v.thumb
                thumb.load(v.thumb) { crossfade(true) }
            }
            btnChannel.loadAvatar(v.avatar)
            refreshLike()
            error.visibility = View.GONE
            playIcon.visibility = View.GONE
            setupGestures()
            btnChannel.setOnClickListener {
                val it = item ?: return@setOnClickListener
                it.channelUrl?.let { url -> btnChannel.context.openChannel(url, it.channel, it.avatar) }
            }
            btnLike.setOnClickListener { toggleLike() }
            btnShare.setOnClickListener {
                val it = item ?: return@setOnClickListener
                btnShare.context.shareUrl(ShortsLogic.shareUrl(it.url))
            }
            btnMore.setOnClickListener { it.showVideoMenu(item ?: return@setOnClickListener) }
        }

        fun onCurrent(playing: Boolean, loadingOn: Boolean, err: String?) {
            val ready = playing || !loadingOn
            if (ready && err == null) thumb.visibility = View.GONE else thumb.visibility = View.VISIBLE
            loading.visibility = if (loadingOn && err == null) View.VISIBLE else View.GONE
            playIcon.visibility = if (!playing && err == null && !loadingOn) View.VISIBLE else View.GONE
            error.visibility = if (err != null) View.VISIBLE else View.GONE
            error.text = err.orEmpty()
        }

        fun refreshLike() {
            val filled = ShortsLogic.heartFilled(Likes.state(item?.url.orEmpty()))
            btnLike.setImageResource(if (filled) R.drawable.ic_heart else R.drawable.ic_heart_border)
            btnLike.imageTintList = android.content.res.ColorStateList.valueOf(
                if (filled) 0xFFFF2C55.toInt() else 0xFFFFFFFF.toInt(),
            )
        }

        private fun toggleLike() {
            val it = item ?: return
            val now = Likes.toggle(it, Likes.LIKE)
            refreshLike()
            Toast.makeText(btnLike.context, Likes.message(now, Likes.LIKE), Toast.LENGTH_SHORT).show()
        }

        fun likeFromDoubleTap() {
            val it = item ?: return
            val now = ShortsLogic.afterDoubleTapLike(Likes.state(it.url))
            if (Likes.state(it.url) != now) Likes.set(it, now)
            refreshLike()
            pulseHeart()
        }

        private fun pulseHeart() {
            heartAnim.animate().cancel()
            heartAnim.visibility = View.VISIBLE
            heartAnim.alpha = 1f
            heartAnim.scaleX = 0.4f
            heartAnim.scaleY = 0.4f
            heartAnim.animate().scaleX(1.15f).scaleY(1.15f).setDuration(160)
                .withEndAction {
                    heartAnim.animate().scaleX(1f).scaleY(1f).setDuration(80)
                        .withEndAction {
                            heartAnim.animate().alpha(0f).setStartDelay(200).setDuration(180)
                                .withEndAction { heartAnim.visibility = View.GONE }
                                .start()
                        }.start()
                }.start()
        }

        @SuppressLint("ClickableViewAccessibility")
        private fun setupGestures() {
            val detector = GestureDetectorCompat(itemView.context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    ShortsPlayback.togglePlay()
                    return true
                }
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    likeFromDoubleTap()
                    return true
                }
            })
            detector.setIsLongpressEnabled(false)
            itemView.findViewById<View>(R.id.tapLayer).setOnTouchListener { _, ev ->
                detector.onTouchEvent(ev)
                ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_DOWN
            }
        }
    }
}
