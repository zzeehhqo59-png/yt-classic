package com.bear.ytclassic

import coil3.load

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.GestureDetectorCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.exoplayer2.ui.StyledPlayerView

interface ShortsPageHost {
    fun pagerLeftIdle(): Boolean
    fun notePointerDown()
    fun isCurrentPage(position: Int): Boolean
    fun currentPageIndex(): Int
    fun msSincePageSelected(): Long
    fun chromeHidden(): Boolean
    fun commentsOpen(): Boolean
    fun restoreChrome()
    fun onLike(item: VideoItem)
    fun onComment(item: VideoItem)
    fun onSave(item: VideoItem)
    fun onShare(item: VideoItem)
    fun onFollow(item: VideoItem)
    fun retryClip()
}

class ShortsPagerAdapter(private val host: ShortsPageHost) : RecyclerView.Adapter<ShortsPagerAdapter.Holder>() {
    var items: List<VideoItem> = emptyList()
        private set
    var currentIndex = 0
        private set

    @SuppressLint("NotifyDataSetChanged")
    fun set(list: List<VideoItem>, start: Int) {
        items = list
        held = emptyList()
        currentIndex = start.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        notifyDataSetChanged()
    }

    fun append(more: List<VideoItem>): Int = insertAfter(items.lastIndex, more)

    /** Same-channel clips kept back by anti-streak; offered again with the next batch. */
    private var held: List<VideoItem> = emptyList()

    /** Inserts after [index]; returns how many clips were added. */
    fun insertAfter(index: Int, more: List<VideoItem>): Int {
        val have = items.map { ShortsLogic.clipId(it.url) }.toSet()
        val at = (index + 1).coerceIn(0, items.size)
        val fresh = { list: List<VideoItem> -> list.filter { it.url.isNotEmpty() && ShortsLogic.clipId(it.url) !in have } }
        val r = ShortsAhead.arrange(
            fresh(more), fresh(held),
            before = items.getOrNull(at - 1)?.let { ShortsSpread.key(it) },
            after = items.getOrNull(at)?.let { ShortsSpread.key(it) },
            ahead = ShortsAhead.ahead(currentIndex, items.size),
        )
        held = r.held
        val add = r.add
        if (add.isEmpty()) return 0
        items = items.take(at) + add + items.drop(at)
        notifyItemRangeInserted(at, add.size)
        return add.size
    }

    /**
     * Fill dates on clips after [playingIndex] and re-sort that tail newest first (anti-streak
     * vs the playing clip). The playing clip and everything before it stay put.
     */
    fun applyDatesAndResort(playingIndex: Int, dates: Map<String, Long>): Boolean {
        if (dates.isEmpty() || items.isEmpty()) return false
        val at = playingIndex.coerceIn(0, items.lastIndex)
        val tail = items.drop(at + 1)
        if (tail.isEmpty()) return false
        val dated = ChannelDates.apply(tail, dates)
        val resorted = ShortsDiscover.reorder(dated, before = ShortsSpread.key(items[at]))
        val same = resorted.size == tail.size && resorted.indices.all {
            resorted[it].url == tail[it].url && resorted[it].uploadedMs == tail[it].uploadedMs
        }
        if (same) return false
        items = items.take(at + 1) + resorted
        notifyItemRangeChanged(at + 1, resorted.size)
        return true
    }

    fun markCurrent(index: Int) { currentIndex = index }

    private val commentCounts = HashMap<String, Long>()
    private val holders = HashSet<Holder>()

    fun setCommentCount(url: String, n: Long) {
        commentCounts[url] = n
        val i = items.indexOfFirst { it.url == url }
        if (i >= 0) notifyItemChanged(i, PAYLOAD_COUNTS)
    }

    fun commentCount(url: String): Long = commentCounts[url] ?: -1L

    @SuppressLint("NotifyDataSetChanged")
    fun removeWhere(pred: (VideoItem) -> Boolean): Int {
        val next = items.filterNot(pred)
        val gone = items.size - next.size
        if (gone == 0) return 0
        items = next
        currentIndex = currentIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        notifyDataSetChanged()
        return gone
    }

    fun refresh(item: VideoItem) {
        val i = items.indexOfFirst { it.url == item.url }
        if (i >= 0) notifyItemChanged(i, PAYLOAD_COUNTS)
    }

    fun tickProgress() {
        holders.forEach { it.syncProgress() }
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_shorts_page, parent, false)
        return Holder(v).also { setupGestures(it) }
    }

    override fun onBindViewHolder(h: Holder, position: Int) = bind(h, items[position], full = true)

    override fun onBindViewHolder(h: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) onBindViewHolder(h, position)
        else bind(h, items[position], full = false)
    }

    override fun onViewAttachedToWindow(h: Holder) { holders += h }
    override fun onViewDetachedFromWindow(h: Holder) { holders -= h }

    override fun onViewRecycled(h: Holder) {
        holders -= h
        if (h.playerView.player === ShortsPlayback.currentPlayer()) ShortsPlayback.unbind(h.playerView)
        else h.playerView.player = null
        h.item = null
    }

    private fun bind(h: Holder, item: VideoItem, full: Boolean) {
        h.item = item
        if (full) {
            h.title.text = item.title
            h.error.setOnClickListener { host.retryClip() }
            h.like.setOnClickListener { toggleLike(item, h.itemView.context); syncActions(h, item) }
            h.comment.setOnClickListener { host.onComment(item) }
            h.save.setOnClickListener { host.onSave(item); syncActions(h, item) }
            h.share.setOnClickListener { h.itemView.context.shareUrl(ShortsLogic.shareUrl(item.url)) }
            h.follow.setOnClickListener { host.onFollow(item); syncActions(h, item) }
        }
        // the poster sits above the reused player view: no stale frame of another clip shows through
        val poster = ShortsAhead.posterUrl(item)
        if (h.poster.tag != poster) {
            h.poster.tag = poster
            if (poster == null) h.poster.setImageDrawable(null)
            else h.poster.load(poster)
        }
        h.newBadge.visibility = if (NewBadge.isNew(item)) View.VISIBLE else View.GONE
        bindChannel(h, item)
        syncActions(h, item)
        syncChrome(h)
        syncPlayIcon(h)
        h.syncProgress()
    }

    private fun bindChannel(h: Holder, item: VideoItem) {
        val o = ShortsPlayback.owner(item)
        val channelUrl = o.url
        val avatar = o.avatar
        h.name.text = ShortsClip.handle(o.name, channelUrl)
        h.avatar.loadAvatar(avatar)
        val open = View.OnClickListener { h.itemView.context.openChannel(channelUrl, o.name, avatar) }
        h.avatar.setOnClickListener(open)
        h.name.setOnClickListener(open)
        h.avatar.isClickable = !channelUrl.isNullOrBlank()
        h.name.isClickable = !channelUrl.isNullOrBlank()
    }

    private fun syncActions(h: Holder, item: VideoItem) {
        val liked = Likes.state(item.url) > 0
        h.like.setColorFilter(if (liked) Color.RED else Color.WHITE)
        val remote = ShortsPlayback.clip(item.url)?.likeCount ?: -1L
        h.likeCount.text = ShortsClip.countLabel(if (remote > 0) remote else if (liked) 1 else 0)
        val comments = commentCount(item.url)
        h.commentCount.text = ShortsClip.countLabel(comments)
        val saved = Playlists.contains(Playlists.WATCH_LATER, item.url)
        h.save.setImageResource(if (saved) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border)
        val url = ShortsPlayback.owner(item).url
        val followed = !url.isNullOrBlank() && Subs.isSubscribed(url)
        h.follow.text = if (followed) "ติดตามแล้ว" else "ติดตาม"
        h.follow.setBackgroundResource(if (followed) R.drawable.bg_shorts_following else R.drawable.bg_shorts_follow)
        h.follow.visibility = if (url.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    fun syncChrome() { holders.forEach { syncChrome(it) } }

    private fun syncChrome(h: Holder) {
        val show = !host.chromeHidden() && !host.commentsOpen()
        val vis = if (show) View.VISIBLE else View.GONE
        h.rail.visibility = vis
        h.meta.visibility = vis
        h.track.visibility = vis
    }

    fun syncPlayIcon() { holders.forEach { syncPlayIcon(it) } }

    private fun syncPlayIcon(h: Holder) {
        val current = host.isCurrentPage(h.bindingAdapterPosition)
        val show = current && !ShortsPlayback.isPlaying() && ShortsPlayback.ui.value.error == null && !ShortsPlayback.ui.value.loading
        val ui = ShortsPlayback.ui.value
        h.play.visibility = if (show) View.VISIBLE else View.GONE
        // never under the retry pill (offline: spinner and pill overlapped)
        h.loading.visibility = if (current && ui.loading && !ui.firstFrame && ui.error == null) View.VISIBLE else View.GONE
        h.error.visibility = if (current && ui.error != null) View.VISIBLE else View.GONE
        // poster covers the player until THIS clip has drawn its first frame (and on any error)
        h.poster.visibility = if (ShortsLogic.showVideo(current, ui.firstFrame, ui.error, ui.url, h.item?.url)) View.GONE else View.VISIBLE
    }

    private fun toggleLike(item: VideoItem, ctx: android.content.Context) {
        val now = Likes.toggle(item, Likes.LIKE)
        Toast.makeText(ctx, Likes.message(now, Likes.LIKE), Toast.LENGTH_SHORT).show()
    }

    private fun likeFromDoubleTap(item: VideoItem) {
        val now = ShortsLogic.afterDoubleTapLike(Likes.state(item.url))
        if (Likes.state(item.url) != now) Likes.set(item, now)
    }

    private fun setupGestures(h: Holder) {
        val slop = ViewConfiguration.get(h.itemView.context).scaledTouchSlop.toFloat()
        var downX = 0f
        var downY = 0f
        var cancelled = false
        var travel = 0f
        var downPage = 0
        val gd = GestureDetectorCompat(h.itemView.context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                // MOVE often never reaches this child (ViewPager2 intercept). Use UP/confirm coords too.
                travel = maxOf(travel, ShortsTap.travel(e.x - downX, e.y - downY))
                if (travel > slop) cancelled = true
                val action = ShortsTap.onConfirmedTap(
                    isCurrentPage = host.isCurrentPage(h.bindingAdapterPosition),
                    pagerLeftIdleDuringPointer = host.pagerLeftIdle(),
                    cancelled = cancelled,
                    travelPx = travel,
                    touchSlopPx = slop,
                    chromeHidden = host.chromeHidden(),
                    pageChangedSinceDown = host.currentPageIndex() != downPage,
                    msSincePageSelected = host.msSincePageSelected(),
                )
                when (action) {
                    ShortsTap.Action.TogglePlay -> {
                        ShortsPlayback.togglePlay()
                        syncPlayIcon(h)
                    }
                    ShortsTap.Action.RestoreChrome -> host.restoreChrome()
                    ShortsTap.Action.Ignore -> { }
                }
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (host.chromeHidden()) { host.restoreChrome(); return true }
                val item = h.item ?: return true
                likeFromDoubleTap(item)
                syncActions(h, item)
                return true
            }
        })
        gd.setIsLongpressEnabled(false)
        // the pill must get its click even if the finger moves a little (ViewPager2 would steal it)
        h.error.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true)
            false
        }
        h.tap.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x; downY = ev.y; cancelled = false; travel = 0f
                    downPage = host.currentPageIndex()
                    host.notePointerDown()
                }
                MotionEvent.ACTION_MOVE -> {
                    travel = maxOf(travel, ShortsTap.travel(ev.x - downX, ev.y - downY))
                    if (travel > slop) cancelled = true
                }
                MotionEvent.ACTION_UP -> {
                    travel = maxOf(travel, ShortsTap.travel(ev.x - downX, ev.y - downY))
                    if (travel > slop) cancelled = true
                }
                MotionEvent.ACTION_CANCEL -> cancelled = true
            }
            if (ev.actionMasked == MotionEvent.ACTION_UP && ShortsTap.retryOnTap(
                    errorShowing = ShortsPlayback.ui.value.error != null,
                    isCurrentPage = host.isCurrentPage(h.bindingAdapterPosition),
                    cancelled = cancelled, travelPx = travel, touchSlopPx = slop,
                )) {
                // full-page tap retries; cancel the pending single tap so it cannot pause the reload
                val c = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                gd.onTouchEvent(c); c.recycle()
                host.retryClip()
                syncPlayIcon(h)
                return@setOnTouchListener true
            }
            gd.onTouchEvent(ev)
            ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_UP
        }
    }

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        var item: VideoItem? = null
        val poster: ImageView = v.findViewById(R.id.shortsPoster)
        val playerView: StyledPlayerView = v.findViewById(R.id.shortsPlayer)
        val loading: View = v.findViewById(R.id.shortsLoading)
        val newBadge: View = v.findViewById(R.id.shortsNew)
        val error: TextView = v.findViewById(R.id.shortsError)
        val play: View = v.findViewById(R.id.shortsPlay)
        val tap: View = v.findViewById(R.id.shortsTap)
        val rail: View = v.findViewById(R.id.shortsRail)
        val meta: View = v.findViewById(R.id.shortsMeta)
        val track: View = v.findViewById(R.id.shortsProgressTrack)
        val bar: View = v.findViewById(R.id.shortsProgress)
        val avatar: ImageView = v.findViewById(R.id.shortsAvatar)
        val name: TextView = v.findViewById(R.id.shortsName)
        val follow: TextView = v.findViewById(R.id.shortsFollow)
        val title: TextView = v.findViewById(R.id.shortsTitle)
        val like: ImageButton = v.findViewById(R.id.shortsLike)
        val likeCount: TextView = v.findViewById(R.id.shortsLikeCount)
        val comment: ImageButton = v.findViewById(R.id.shortsComment)
        val commentCount: TextView = v.findViewById(R.id.shortsCommentCount)
        val save: ImageButton = v.findViewById(R.id.shortsSave)
        val share: ImageButton = v.findViewById(R.id.shortsShare)

        fun syncProgress() {
            val (pos, dur) = ShortsPlayback.progress()
            val current = item?.url != null && ShortsPlayback.ui.value.url == item?.url
            val f = if (current && dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
            val w = (track.width * f).toInt()
            bar.layoutParams = bar.layoutParams.apply { width = w }
            bar.requestLayout()
        }
    }

    companion object { private const val PAYLOAD_COUNTS = "counts" }
}
