package com.bear.ytclassic

import android.content.Context
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.DefaultLoadControl
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.audio.AudioAttributes
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.ui.StyledPlayerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * One shared ExoPlayer for the visible Shorts page, plus a second player that
 * prepares the next clip so a swipe can start immediately. Independent of
 * [Playback.player] so the watch / mini-player is only paused, never rebound.
 */
object ShortsPlayback {
    val active = MutableStateFlow(false)

    data class Ui(val playing: Boolean = false, val loading: Boolean = false, val error: String? = null, val url: String? = null)
    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui

    data class Clip(
        val url: String,
        val likeCount: Long = -1,
        val description: CharSequence = "",
        val heights: List<Int> = emptyList(),
        val qualityIndex: Int = 0,
        val autoIndex: Int = 0,
        val hasCaptions: Boolean = false,
        val avatar: String? = null,
        val channelUrl: String? = null,
    ) {
        val height: Int get() = ShortsClip.displayedHeight(heights.getOrNull(qualityIndex) ?: 0) ?: 0
    }

    private val prepared = LinkedHashMap<String, ShortsPrepare.Result>()
    private val _clip = MutableStateFlow<Clip?>(null)
    val clipMeta: StateFlow<Clip?> = _clip
    var ccOn: Boolean = Prefs.ccEnabled
        private set
    var userPickedQuality: Boolean = false
        private set
    var muted: Boolean = false
        private set

    fun clip(url: String?): Clip? = url?.let { u ->
        prepared[u]?.let { toClip(u, it) } ?: _clip.value?.takeIf { it.url == u }
    }

    fun progress(): Pair<Long, Long> {
        val p = current ?: return 0L to 0L
        return p.currentPosition to p.duration.coerceAtLeast(0L)
    }

    /** Resolved video height from the current ExoPlayer, or 0 if not yet known / not a real height. */
    fun playingHeight(): Int {
        val f = current?.videoFormat ?: return 0
        return ShortsClip.displayedHeight(QualityLabel.pixels(f.width, f.height)) ?: 0
    }

    fun toggleMute(): Boolean {
        muted = !muted
        applyVolume()
        return muted
    }

    fun setCaptions(on: Boolean) {
        ccOn = on
        rebuildCurrent(qualityIndex = currentIndex(), userPicked = userPickedQuality)
    }

    fun setQuality(index: Int) {
        val url = currentUrl ?: return
        val r = prepared[url] ?: return
        userPickedQuality = index >= 0
        val idx = if (index < 0) r.autoIndex else index
        rebuildCurrent(qualityIndex = idx, userPicked = userPickedQuality)
    }

    private fun currentIndex(): Int = currentUrl?.let { prepared[it]?.qualityIndex } ?: 0

    private fun rebuildCurrent(qualityIndex: Int, userPicked: Boolean) {
        userPickedQuality = userPicked
        val url = currentUrl ?: return
        val r = prepared[url] ?: return
        val built = ShortsPrepare.rebuild(r, dsFactory, qualityIndex, ccOn)
        remember(url, built)
        val player = current ?: return
        val pos = player.currentPosition
        player.setMediaSource(built.source, pos)
        player.prepare()
        player.playWhenReady = true
        applyVolume()
        applyTextTrack(player)
        resumeOnVisible = true
        syncUi()
    }

    private fun toClip(url: String, r: ShortsPrepare.Result) = Clip(
        url = url,
        likeCount = r.likeCount,
        description = r.description,
        heights = r.built.qualities.map { it.height },
        qualityIndex = r.qualityIndex,
        autoIndex = r.autoIndex,
        hasCaptions = r.hasCaptions,
        avatar = r.avatar,
        channelUrl = r.channelUrl,
    )

    private fun remember(url: String, r: ShortsPrepare.Result) {
        prepared[url] = r
        while (prepared.size > 8) prepared.remove(prepared.keys.first())
        if (url == currentUrl) _clip.value = toClip(url, r)
        ShortsAvatars.put(url, r.channelUrl, r.avatar)
        if (r.avatar.isNullOrBlank() && !r.channelUrl.isNullOrBlank()) fillAvatar(url, r)
    }

    private fun fillAvatar(url: String, r: ShortsPrepare.Result) {
        val ch = r.channelUrl ?: return
        scope.launch {
            val a = ShortsAvatars.resolve(ch) ?: return@launch
            val cur = prepared[url] ?: r
            val next = cur.copy(avatar = a)
            prepared[url] = next
            if (currentUrl == url) _clip.value = toClip(url, next)
        }
    }

    private fun applyVolume() {
        val vol = if (muted) 0f else 1f
        current?.volume = vol
        next?.volume = vol
    }

    private fun applyTextTrack(player: ExoPlayer) {
        val tb = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        tb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !ccOn)
        player.trackSelectionParameters = tb.build()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var app: Context? = null
    private var current: ExoPlayer? = null
    private var next: ExoPlayer? = null
    private var currentUrl: String? = null
    private var nextUrl: String? = null
    private var nextSource: MediaSource? = null
    private var nextReady = false
    private var loadJob: Job? = null
    private var preloadJob: Job? = null
    private var boundView: WeakReference<StyledPlayerView>? = null
    private var resumeOnVisible = false
    private val dsFactory by lazy { YtDataSource.Factory(DownloaderImpl.instance.client) }

    fun setActive(on: Boolean) {
        if (active.value == on) return
        active.value = on
        if (on) Playback.pauseIfPlaying()
    }

    fun isPlaying(): Boolean = current?.let { it.playWhenReady && it.isPlaying } == true

    fun togglePlay() {
        val p = current ?: return
        if (p.playbackState == Player.STATE_IDLE && _ui.value.error != null) return
        ShortsDbg.log("togglePlay from ${p.playWhenReady} url=$currentUrl")
        p.playWhenReady = !p.playWhenReady
        resumeOnVisible = p.playWhenReady
        syncUi()
    }

    fun pause() {
        val p = current ?: return
        resumeOnVisible = p.playWhenReady && p.isPlaying
        p.playWhenReady = false
        syncUi()
    }

    fun onHostResumed() {
        setActive(true)
        if (resumeOnVisible) current?.let { it.playWhenReady = true }
        syncUi()
    }

    fun onHostPaused() {
        val p = current
        ShortsDbg.log("onHostPaused playWhenReady=${p?.playWhenReady} url=$currentUrl")
        resumeOnVisible = p?.playWhenReady == true
        p?.playWhenReady = false
        syncUi()
    }

    fun currentPlayer(): ExoPlayer? = current

    fun bind(view: StyledPlayerView, item: VideoItem, nextItem: VideoItem?) {
        ensure(view.context)
        setActive(true)
        Playback.pauseIfPlaying()
        attach(view)
        val same = currentUrl == item.url && current?.playerError == null &&
            current?.playbackState != Player.STATE_IDLE
        if (same) {
            current?.playWhenReady = true
            resumeOnVisible = true
            preload(nextItem)
            syncUi()
            return
        }
        if (swapIfPrepared(item.url)) {
            preload(nextItem)
            return
        }
        load(item)
        preload(nextItem)
    }

    fun unbind(view: StyledPlayerView? = null) {
        val bound = boundView?.get()
        if (view != null && bound != null && bound !== view) return
        bound?.player = null
        boundView = null
    }

    fun release() {
        loadJob?.cancel(); preloadJob?.cancel()
        boundView?.get()?.player = null
        boundView = null
        current?.release(); next?.release()
        current = null; next = null
        currentUrl = null; nextUrl = null; nextSource = null; nextReady = false
        resumeOnVisible = false
        prepared.clear()
        _clip.value = null
        _ui.value = Ui()
        active.value = false
    }

    private fun ensure(ctx: Context) {
        if (current != null) return
        app = ctx.applicationContext
        current = buildPlayer()
        next = buildPlayer()
    }

    private fun buildPlayer(): ExoPlayer {
        val c = app ?: throw IllegalStateException("ShortsPlayback not initialized")
        return ExoPlayer.Builder(c)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(8_000, 20_000, 1_000, 2_000).build())
            .build()
            .also { p ->
                p.repeatMode = Player.REPEAT_MODE_ONE
                ShortsDbg.attach(p, role = { if (p === current) "current" else if (p === next) "next" else "other" }, url = { if (p === current) currentUrl else nextUrl })
                p.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (player === current) syncUi()
                    }
                })
            }
    }

    private fun attach(view: StyledPlayerView) {
        val prev = boundView?.get()
        if (prev != null && prev !== view) prev.player = null
        view.player = current
        CaptionsApply.applyTo(view.subtitleView)
        boundView = WeakReference(view)
    }

    private fun swapIfPrepared(url: String): Boolean {
        val ready = nextReady && nextUrl == url && nextSource != null && next?.playerError == null
        if (!ready) return false
        val shown = current
        current = next
        next = shown
        next?.stop()
        next?.playWhenReady = ShortsPreload.playWhenReadyBeforePrepare(isVisiblePlayer = false)
        next?.clearMediaItems()
        currentUrl = url
        nextUrl = null
        nextSource = null
        nextReady = false
        current?.playWhenReady = true
        resumeOnVisible = true
        applyVolume()
        currentUrl?.let { u -> prepared[u]?.let { remember(u, it) } }
        boundView?.get()?.player = current
        History.record(itemForUrl(url) ?: return true)
        syncUi()
        return true
    }

    private var lastItem: VideoItem? = null

    private fun itemForUrl(url: String): VideoItem? = lastItem?.takeIf { it.url == url }

    private fun load(item: VideoItem) {
        lastItem = item
        loadJob?.cancel()
        currentUrl = item.url
        current?.stop()
        current?.clearMediaItems()
        _ui.value = Ui(playing = false, loading = true, url = item.url)
        History.record(item)
        val player = current ?: return
        loadJob = scope.launch {
            val result = runCatching { prepareSource(item) }
            if (currentUrl != item.url) return@launch
            result.fold(
                onSuccess = { src ->
                    player.setMediaSource(src)
                    player.prepare()
                    player.repeatMode = Player.REPEAT_MODE_ONE
                    player.playWhenReady = true
                    applyVolume()
                    applyTextTrack(player)
                    resumeOnVisible = true
                    syncUi()
                },
                onFailure = { e ->
                    _ui.value = Ui(playing = false, loading = false, error = Errors.video(e, item), url = item.url)
                },
            )
        }
    }

    private fun preload(item: VideoItem?) {
        preloadJob?.cancel()
        if (item == null || item.url == currentUrl) return
        if (nextUrl == item.url && nextReady) return
        nextUrl = item.url
        nextReady = false
        nextSource = null
        next?.stop()
        next?.playWhenReady = ShortsPreload.playWhenReadyBeforePrepare(isVisiblePlayer = false)
        next?.clearMediaItems()
        val player = next ?: return
        preloadJob = scope.launch {
            val result = runCatching { prepareSource(item) }
            if (nextUrl != item.url) return@launch
            result.onSuccess { src ->
                player.playWhenReady = ShortsPreload.playWhenReadyBeforePrepare(isVisiblePlayer = false)
                nextSource = src
                player.setMediaSource(src)
                player.prepare()
                player.playWhenReady = false
                nextReady = true
            }
        }
    }

    private suspend fun prepareSource(item: VideoItem): MediaSource {
        lastItem = item
        val r = ShortsPrepare.load(item, dsFactory, Prefs.qualityWifi, ccOn)
        withContext(Dispatchers.Main) { remember(item.url, r) }
        return r.source
    }

    private fun syncUi() {
        val p = current
        _ui.value = Ui(
            playing = p?.playWhenReady == true && (p.isPlaying || p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_READY),
            loading = p == null || p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_BUFFERING,
            error = p?.playerError?.let { "เล่นคลิปนี้ไม่ได้" },
            url = currentUrl,
        )
    }
}
