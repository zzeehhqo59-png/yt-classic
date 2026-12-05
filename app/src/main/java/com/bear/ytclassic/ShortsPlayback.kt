package com.bear.ytclassic

import android.content.Context
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.DefaultLoadControl
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.audio.AudioAttributes
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.ui.StyledPlayerView
import com.google.android.exoplayer2.upstream.DataSource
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
 * Visible Shorts player plus kept prev/next neighbors so a swipe back or forward
 * resumes instantly. Media is served through a bounded [ShortsCache]. Independent
 * of [Playback.player] so the watch / mini-player is only paused, never rebound.
 */
object ShortsPlayback {
    val active = MutableStateFlow(false)

    data class Ui(val playing: Boolean = false, val loading: Boolean = false, val error: String? = null, val url: String? = null, val firstFrame: Boolean = false)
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
        val channelName: String? = null,
    ) {
        val height: Int get() = ShortsClip.displayedHeight(heights.getOrNull(qualityIndex) ?: 0) ?: 0
    }

    private val prepared = LinkedHashMap<String, ShortsPrepare.Result>()
    private val itemsByUrl = LinkedHashMap<String, VideoItem>()
    private val positions = LinkedHashMap<String, Long>()
    private val _clip = MutableStateFlow<Clip?>(null)
    val clipMeta: StateFlow<Clip?> = _clip
    var ccOn: Boolean = Prefs.ccEnabled
        private set
    var userPickedQuality: Boolean = false
        private set
    var muted: Boolean = false
        private set

    /** Channel to show / open / follow for [item]: the real uploader once known. */
    fun owner(item: VideoItem): ShortsOwner.Owner {
        val c = clip(item.url)
        val realUrl = c?.channelUrl
        return ShortsOwner.resolve(item, c?.channelName, realUrl, c?.avatar, ShortsAvatars.get(item.url, realUrl))
    }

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
        val built = ShortsPrepare.rebuild(r, dataSourceFactory(), qualityIndex, ccOn)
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
        channelName = r.channelName,
    )

    private fun remember(url: String, r: ShortsPrepare.Result) {
        prepared[url] = r
        while (prepared.size > 8) prepared.remove(prepared.keys.first())
        if (url == currentUrl) _clip.value = toClip(url, r)
        ShortsAvatars.put(url, r.channelUrl, r.avatar)
        if (r.avatar.isNullOrBlank() && !r.channelUrl.isNullOrBlank()) fillAvatar(url, r)
    }

    private fun rememberItem(item: VideoItem) {
        itemsByUrl[item.url] = item
        while (itemsByUrl.size > 16) itemsByUrl.remove(itemsByUrl.keys.first())
    }

    private fun savePos(url: String?, player: ExoPlayer?) {
        if (url.isNullOrEmpty() || player == null) return
        val p = player.currentPosition
        if (p > 0L) {
            positions[url] = p
            while (positions.size > 16) positions.remove(positions.keys.first())
        }
    }

    private fun savedPos(url: String): Long = positions[url] ?: 0L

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
        prev?.volume = vol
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
    private var prev: ExoPlayer? = null
    private var currentUrl: String? = null
    private var nextUrl: String? = null
    private var prevUrl: String? = null
    private var nextReady = false
    private var prevReady = false
    private var loadJob: Job? = null
    /** getInfo failure for this URL; kept until the next load so later UI syncs don't erase it. */
    private var loadError: Pair<String, String>? = null
    private var idleJob: Job? = null
    private var preloadJob: Job? = null
    private var prevPreloadJob: Job? = null
    private var boundView: WeakReference<StyledPlayerView>? = null
    private var resumeOnVisible = false
    private var cachedFactory: DataSource.Factory? = null

    private fun dataSourceFactory(): DataSource.Factory {
        cachedFactory?.let { return it }
        val ctx = app ?: throw IllegalStateException("ShortsPlayback not initialized")
        return ShortsCache.wrap(ctx, YtDataSource.Factory(DownloaderImpl.instance.client)).also { cachedFactory = it }
    }

    fun setActive(on: Boolean) {
        if (active.value == on) return
        active.value = on
        if (on) Playback.pauseIfPlaying()
        // free the 3 players (and decoders) once Shorts has been out of view for a while
        idleJob?.cancel()
        idleJob = if (on) null else scope.launch {
            kotlinx.coroutines.delay(ShortsLogic.IDLE_RELEASE_MS)
            if (!active.value) release()
        }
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

    private var retryOnceUrl: String? = null
    private var onRetryFail: (() -> Unit)? = null
    @Volatile private var firstFrame = false

    fun evictPrepared(url: String) {
        val id = ShortsLogic.clipId(url)
        val keys = prepared.keys.filter { ShortsLogic.clipId(it) == id }.toList()
        for (k in keys) {
            prepared.remove(k)?.let { ShortsCache.evictInfo(it.info) }
        }
        // SimpleCache entries of the cached StreamInfo too (watch?v= and /shorts/ share one videoId key)
        ShortsStreamCache.get(url)?.let { ShortsCache.evictInfo(it) }
        ShortsStreamCache.evict(url)
    }

    /** Evict stale prepared + stream cache, reload; if it fails again, skip to the next clip. */
    fun retryCurrent(onFailSkip: () -> Unit) {
        val item = lastItem ?: itemForUrl(currentUrl ?: return) ?: return
        ShortsDbg.log("retry evict url=${item.url}")
        evictPrepared(item.url)
        current?.stop()
        current?.clearMediaItems()
        retryOnceUrl = item.url
        onRetryFail = onFailSkip
        firstFrame = false
        load(item)
    }

    /** Reload (retry) of [url] failed again: hand over to the skip rule once. */
    private fun failRetry(url: String?) {
        if (url == null || retryOnceUrl != url) return
        retryOnceUrl = null
        val skip = onRetryFail
        onRetryFail = null
        skip?.invoke()
    }

    /** Prepare the first clip in the hidden next player before the page binds; bind then swaps it in. */
    fun prewarm(ctx: Context, item: VideoItem?) {
        if (item == null || item.url.isEmpty() || currentUrl != null) return
        ensure(ctx)
        if (nextUrl == item.url && (nextReady || preloadJob?.isActive == true)) return
        rememberItem(item)
        preload(item, isNext = true)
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
        savePos(currentUrl, p)
        p?.playWhenReady = false
        syncUi()
    }

    fun currentPlayer(): ExoPlayer? = current

    fun bind(view: StyledPlayerView, item: VideoItem, nextItem: VideoItem?, prevItem: VideoItem? = null) {
        ensure(view.context)
        setActive(true)
        Playback.pauseIfPlaying()
        attach(view)
        rememberItem(item)
        nextItem?.let { rememberItem(it) }
        prevItem?.let { rememberItem(it) }
        // an in-flight load (incl. a retry) must never be cancelled by a rebind
        val same = currentUrl == item.url && (loadJob?.isActive == true ||
            (current?.playerError == null && current?.playbackState != Player.STATE_IDLE))
        if (same) {
            current?.playWhenReady = true
            resumeOnVisible = true
            prepareNeighbors(prevItem, nextItem)
            syncUi()
            return
        }
        if (swapTo(item.url)) {
            attach(view)
            prepareNeighbors(prevItem, nextItem)
            return
        }
        load(item)
        prepareNeighbors(prevItem, nextItem)
    }

    fun unbind(view: StyledPlayerView? = null) {
        val bound = boundView?.get()
        if (view != null && bound != null && bound !== view) return
        bound?.player = null
        boundView = null
    }

    /** Frees all players; saved positions stay so the clip resumes where it was when Shorts is shown again. */
    fun release() {
        savePos(currentUrl, current)
        idleJob?.cancel(); idleJob = null
        loadJob?.cancel(); preloadJob?.cancel(); prevPreloadJob?.cancel()
        loadError = null
        boundView?.get()?.player = null
        boundView = null
        listOfNotNull(current, next, prev).forEach { CaptionsApply.detach(it); it.release() }
        current = null; next = null; prev = null
        currentUrl = null; nextUrl = null; prevUrl = null
        nextReady = false; prevReady = false
        resumeOnVisible = false
        prepared.clear()
        itemsByUrl.clear()
        _clip.value = null
        _ui.value = Ui()
        active.value = false
    }

    private fun ensure(ctx: Context) {
        if (current != null) return
        app = ctx.applicationContext
        current = buildPlayer()
        next = buildPlayer()
        prev = buildPlayer()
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
                ShortsDbg.attach(p, role = {
                    when {
                        p === current -> "current"
                        p === next -> "next"
                        p === prev -> "prev"
                        else -> "other"
                    }
                }, url = {
                    when {
                        p === current -> currentUrl
                        p === next -> nextUrl
                        p === prev -> prevUrl
                        else -> null
                    }
                })
                p.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (player === current) syncUi()
                    }
                    override fun onRenderedFirstFrame() {
                        if (p === current) {
                            firstFrame = true
                            if (retryOnceUrl == currentUrl) { retryOnceUrl = null; onRetryFail = null }
                            syncUi()
                        }
                    }
                    override fun onPlayerError(error: com.google.android.exoplayer2.PlaybackException) {
                        if (p === current) {
                            ProblemLog.failure(ProblemLogFormat.KIND_PLAY, "Shorts: เล่นคลิป (${error.errorCodeName})", error, ShortsLogic.failDetail(currentUrl, error.errorCodeName))
                            ShortsErrors.note(currentUrl, error)
                            failRetry(currentUrl)
                        }
                    }
                })
            }
    }

    private fun attach(view: StyledPlayerView) {
        val old = boundView?.get()
        if (old != null && old !== view) old.player = null
        view.player = current
        current?.let { player -> view.subtitleView?.let { CaptionsApply.applyTo(it, player) } }
        boundView = WeakReference(view)
    }

    private fun swapTo(url: String): Boolean {
        val nextOk = nextReady && nextUrl == url && next?.playerError == null &&
            next?.playbackState != Player.STATE_IDLE
        val prevOk = prevReady && prevUrl == url && prev?.playerError == null &&
            prev?.playbackState != Player.STATE_IDLE
        if (!nextOk && !prevOk) return false
        savePos(currentUrl, current)
        if (nextOk) rotateForward() else rotateBack()
        current?.playWhenReady = true
        resumeOnVisible = true
        applyVolume()
        applyTextTrack(current ?: return true)
        currentUrl?.let { u -> prepared[u]?.let { remember(u, it) } }
        itemForUrl(url)?.let { History.record(it) }
        syncUi()
        ShortsDbg.log("swapTo url=$url dir=${if (nextOk) "fwd" else "back"} pos=${current?.currentPosition}")
        return true
    }

    private fun rotateForward() {
        evict(prev)
        val evicted = prev
        prev = current
        prevUrl = currentUrl
        prevReady = current != null && currentUrl != null
        prev?.playWhenReady = ShortsPreload.playWhenReadyBeforePrepare(isVisiblePlayer = false)
        current = next
        currentUrl = nextUrl
        next = evicted
        nextUrl = null
        nextReady = false
    }

    private fun rotateBack() {
        evict(next)
        val evicted = next
        next = current
        nextUrl = currentUrl
        nextReady = current != null && currentUrl != null
        next?.playWhenReady = ShortsPreload.playWhenReadyBeforePrepare(isVisiblePlayer = false)
        current = prev
        currentUrl = prevUrl
        prev = evicted
        prevUrl = null
        prevReady = false
    }

    private fun evict(player: ExoPlayer?) {
        player ?: return
        val url = when {
            player === prev -> prevUrl
            player === next -> nextUrl
            else -> null
        }
        savePos(url, player)
        player.playWhenReady = ShortsPreload.playWhenReadyBeforePrepare(isVisiblePlayer = false)
        player.stop()
        player.clearMediaItems()
    }

    private var lastItem: VideoItem? = null

    private fun itemForUrl(url: String): VideoItem? = itemsByUrl[url] ?: lastItem?.takeIf { it.url == url }

    private fun load(item: VideoItem) {
        lastItem = item
        rememberItem(item)
        loadJob?.cancel()
        savePos(currentUrl, current)
        currentUrl = item.url
        current?.stop()
        current?.clearMediaItems()
        firstFrame = false
        loadError = null
        _ui.value = Ui(playing = false, loading = true, url = item.url, firstFrame = false)
        History.record(item)
        val player = current ?: return
        val reuse = prepared[item.url] != null
        ShortsDbg.log("load ${if (reuse) "reusePrepared" else "reload"} url=${item.url} pos=${savedPos(item.url)}")
        loadJob = scope.launch {
            val result = runCatching { sourceFor(item) }
            if (currentUrl != item.url) return@launch
            result.fold(
                onSuccess = { src ->
                    player.setMediaSource(src, savedPos(item.url))
                    player.prepare()
                    player.repeatMode = Player.REPEAT_MODE_ONE
                    player.playWhenReady = true
                    applyVolume()
                    applyTextTrack(player)
                    resumeOnVisible = true
                    syncUi()
                },
                onFailure = { e ->
                    val msg = Errors.video(e, item)
                    loadError = item.url to msg
                    _ui.value = Ui(playing = false, loading = false, error = msg, url = item.url)
                    ProblemLog.failure(ProblemLogFormat.KIND_LOAD, "Shorts: โหลดคลิป", e, ShortsLogic.failDetail(item.url, msg))
                    ShortsErrors.note(item.url, e)
                    failRetry(item.url)
                },
            )
        }
    }

    private fun prepareNeighbors(prevItem: VideoItem?, nextItem: VideoItem?) {
        preload(nextItem, isNext = true)
        preload(prevItem, isNext = false)
    }

    private fun preload(item: VideoItem?, isNext: Boolean) {
        if (item == null || item.url == currentUrl) return
        if (isNext && nextUrl == item.url && nextReady) return
        if (!isNext && prevUrl == item.url && prevReady) return
        val player = if (isNext) next else prev
        if (isNext) {
            preloadJob?.cancel()
            nextUrl = item.url
            nextReady = false
        } else {
            prevPreloadJob?.cancel()
            prevUrl = item.url
            prevReady = false
        }
        player?.playWhenReady = ShortsPreload.playWhenReadyBeforePrepare(isVisiblePlayer = false)
        player?.stop()
        player?.clearMediaItems()
        val p = player ?: return
        rememberItem(item)
        val job = scope.launch {
            val result = runCatching { sourceFor(item) }
            if ((if (isNext) nextUrl else prevUrl) != item.url) return@launch
            result.onSuccess { src ->
                p.playWhenReady = ShortsPreload.playWhenReadyBeforePrepare(isVisiblePlayer = false)
                p.setMediaSource(src, savedPos(item.url))
                p.prepare()
                p.playWhenReady = false
                if (isNext) nextReady = true else prevReady = true
                ShortsDbg.log("preload ${if (isNext) "next" else "prev"} ready url=${item.url}")
            }
        }
        if (isNext) preloadJob = job else prevPreloadJob = job
    }

    private suspend fun sourceFor(item: VideoItem): MediaSource {
        lastItem = item
        val cached = prepared[item.url]
        val r = if (cached != null) {
            ShortsPrepare.rebuild(cached, dataSourceFactory(), cached.qualityIndex, ccOn)
        } else {
            ShortsPrepare.load(item, dataSourceFactory(), Prefs.qualityWifi, ccOn)
        }
        withContext(Dispatchers.Main) { remember(item.url, r) }
        return r.source
    }

    private fun syncUi() {
        val p = current
        // while (re)loading the same clip show the spinner, not a stale error
        val loadingNow = loadJob?.isActive == true
        val failed = loadError?.takeIf { it.first == currentUrl }?.second
        _ui.value = Ui(
            playing = p?.playWhenReady == true && (p.isPlaying || p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_READY),
            loading = loadingNow || (failed == null && (p == null || p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_BUFFERING)),
            error = ShortsLogic.uiError(loadingNow, failed, p?.playerError != null),
            url = currentUrl,
            firstFrame = firstFrame && currentUrl != null,
        )
    }
}
