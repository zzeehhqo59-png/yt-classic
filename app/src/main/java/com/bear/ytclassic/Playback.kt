package com.bear.ytclassic

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.DefaultLoadControl
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.MediaMetadata
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.audio.AudioAttributes
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.source.MergingMediaSource
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.source.SingleSampleMediaSource
import com.google.android.exoplayer2.util.MimeTypes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.SubtitlesStream
import java.time.OffsetDateTime
import java.util.Locale

/** One app-wide player shared by the watch page, the mini player, the popup (PiP) and the notification. */
object Playback {
    data class Quality(val label: String, val height: Int, val build: () -> MediaSource)
    data class State(
        val item: VideoItem? = null,
        val info: StreamInfo? = null,
        val loading: Boolean = false,
        val error: String? = null,
    )

    private lateinit var app: Context
    private val scope = MainScope()
    /** History reads/writes off the main thread, one at a time so a save and the next resume read stay in order. */
    private val dbIo = Dispatchers.IO.limitedParallelism(1)
    private val handler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    /** True while the watch page is shown as a popup (PiP); the mini bar hides then so the popup keeps the video. */
    val pip = MutableStateFlow(false)
    /** True while the full watch page exists; the mini bar stays hidden (and off the video surface) meanwhile. */
    val watchActive = MutableStateFlow(false)
    var qualities: List<Quality> = emptyList(); private set
    var current = -1; private set
    var live = false; private set
    private var subtitles: List<SubtitlesStream> = emptyList()
    private var localSubs: List<SubtitleFiles.Local> = emptyList()
    var audioTracks: List<AudioTracks.Track> = emptyList(); private set
    var currentAudio: AudioTracks.Track? = null; private set
    private val _autoplay = kotlinx.coroutines.flow.MutableStateFlow<Autoplay.Offer?>(null)
    val autoplayOffer: StateFlow<Autoplay.Offer?> = _autoplay
    private var loadJob: Job? = null
    private val dsFactory by lazy { YtDataSource.Factory(DownloaderImpl.instance.client) }
    private var appVisible = true
    /** Playing a downloaded file (no network, no re-fetch on errors). */
    var offline = false; private set
    private var offlineUri: android.net.Uri? = null
    /** 6.3.8: the current video is news (official list or category News & Politics). */
    private val _news = MutableStateFlow(false)
    val newsNow: StateFlow<Boolean> = _news
    /** 6.3.8: video track off while the app is in front (news clips, from the watch page button). */
    private val _audioOnly = MutableStateFlow(false)
    val audioOnly: StateFlow<Boolean> = _audioOnly
    private fun noResume() = _news.value && NewsPrefs.noResume

    @Volatile private var playerCreated = false
    val player: ExoPlayer by lazy {
        ExoPlayer.Builder(app)
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 60_000, 2_500, 5_000).build())
            .build().also { p ->
                playerCreated = true
                StableVolume.bind(p)   // 6.3.9, off unless switched on
                p.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        savePosition()
                        if (offline) {
                            val it = _state.value.item
                            it?.url?.let { u -> runCatching { Downloads.markIncomplete(u) } }
                            if (it != null && isOnline()) {
                                android.util.Log.d(DlLogic.LOG, "offline file failed, falling back to stream ${it.url}")
                                handler.post { open(it) }
                                return
                            }
                            _state.value = _state.value.copy(loading = false, error = "เล่นไฟล์ที่ดาวน์โหลดไว้ไม่ได้\n(ไฟล์อาจถูกลบหรือเสียหาย)")
                            ProblemLog.failure(ProblemLogFormat.KIND_PLAY, "เล่นไฟล์ที่ดาวน์โหลด", error, it?.url)
                            return
                        }
                        if (StreamRecovery.shouldRetry(error.errorCode, retries, offline) && _state.value.item != null) {
                            retries++
                            lastRetryAt = System.currentTimeMillis()
                            _state.value = _state.value.copy(loading = true, error = null)
                            handler.removeCallbacks(recoverGo)
                            handler.postDelayed(recoverGo, StreamRecovery.delayMs(retries))
                            return
                        }
                        _state.value = _state.value.copy(loading = false, error = "เล่นวิดีโอไม่ได้ ลองเลือกคุณภาพอื่น\n(${error.errorCodeName})")
                        ProblemLog.failure(ProblemLogFormat.KIND_PLAY, "เล่นวิดีโอ (${error.errorCodeName})", error, _state.value.item?.url)
                    }
                    override fun onPlaybackStateChanged(s: Int) {
                        if (Autoplay.shouldCancel(s, _autoplay.value != null)) cancelAutoplay()
                        if (s == Player.STATE_READY && _state.value.loading) _state.value = _state.value.copy(loading = false)
                        if (s == Player.STATE_READY && System.currentTimeMillis() - lastRetryAt > 60_000) retries = 0
                        if (s == Player.STATE_ENDED) {
                            _state.value.item?.let { val d = p.duration; if (d > 0 && !noResume()) scope.launch(dbIo) { History.updatePosition(it.url, d, d) } }
                            if (SleepTimer.onVideoEnded()) return
                            offerAutoplay()
                        }
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        Prefs.lastPlayedAt = System.currentTimeMillis()
                        if (!isPlaying) savePosition()
                        handler.removeCallbacks(saver); if (isPlaying) handler.postDelayed(saver, 5000)
                    }
                })
            }
    }

    private val saver = object : Runnable {
        override fun run() {
            savePosition()
            if (player.isPlaying) { Prefs.lastPlayedAt = System.currentTimeMillis(); handler.postDelayed(this, 5000) }
        }
    }

    private val recoverGo = Runnable { refetch() }

    fun pauseIfPlaying() {
        if (!playerCreated) return
        if (player.playWhenReady || player.isPlaying) player.pause()
    }

    fun init(c: Context) {
        app = c.applicationContext
        NetworkWatch(app) { recoverIfNeeded() }.start()
        SleepTimer.init { player.pause() }
    }

    fun recoverIfNeeded() {
        val st = _state.value
        val idle = player.playbackState == Player.STATE_IDLE
        if (!StreamRecovery.shouldRefetchOnNetworkRestore(st.item != null, offline, st.error != null, player.playWhenReady, idle)) return
        retries = 0
        refetch()
    }

    // ---- previous / next (old-app buttons) ----
    /** Videos watched before the current one in this session (for ⏮). */
    private val back = ArrayList<VideoItem>()
    private var goingBack = false
    fun relatedItem(): VideoItem? =
        _state.value.info?.let { NewsWatch.related(it) }?.firstOrNull { it.unplayableBadge() == null && !it.live && !it.upcoming }

    /** Up next = user/playlist queue, else the first playable related video. */
    fun nextItem(): VideoItem? = if (offline) null else PlayQueue.peekNext() ?: relatedItem()

    fun next() { cancelAutoplay(); nextItem()?.let { open(it) } }

    /** ⏮: restart the video if it has played a while, else go back to the previous one. */
    fun prev() {
        cancelAutoplay()
        val ended = player.playbackState == Player.STATE_ENDED
        if (PlaybackNav.shouldRestart(player.currentPosition, back.isNotEmpty())) { player.seekTo(0); if (ended) player.play(); return }
        PlayQueue.peekPrev()?.let { open(it); return }
        if (back.isEmpty()) return
        goingBack = true
        try { open(back.removeAt(back.size - 1)) } finally { goingBack = false }
    }

    fun cancelAutoplay() {
        handler.removeCallbacks(autoplayGo)
        _autoplay.value = null
    }

    fun confirmAutoplay() {
        val n = _autoplay.value?.next
        cancelAutoplay()
        n?.let { open(it) }
    }

    private val autoplayGo = Runnable {
        val n = _autoplay.value?.next
        _autoplay.value = null
        n?.let { open(it) }
    }

    private fun offerAutoplay() {
        cancelAutoplay()
        val next = Autoplay.nextAfterEnd(Prefs.autoplay, offline, live, PlayQueue.peekNext(), relatedItem()) ?: return
        _autoplay.value = Autoplay.Offer(next, System.currentTimeMillis())
        handler.postDelayed(autoplayGo, Autoplay.DELAY_MS)
    }

    private var retries = 0
    private var lastRetryAt = 0L
    private var resumeAt = 0L

    /** Re-extract the video (fresh URLs) and continue at the same position. */
    private fun refetch() {
        val item = _state.value.item ?: return
        resumeAt = if (live) 0 else player.currentPosition.coerceAtLeast(0)
        val label = qualities.getOrNull(current)?.label
        val attempt = retries
        loadJob?.cancel()
        _state.value = _state.value.copy(loading = true, error = null)
        runCatching { ContextCompat.startForegroundService(app, Intent(app, PlaybackService::class.java)) }
        loadJob = scope.launch {
            try {
                val info = Repo.stream(item.url)
                qualities = buildQualities(info)
                if (qualities.isEmpty()) throw ContentNotAvailableException("no streams")
                var idx = qualities.indexOfFirst { it.label == label }
                // second attempt: leave adaptive (DASH) mode for a plain progressive stream
                if (idx < 0 || (attempt >= 2 && qualities[idx].height == AUTO)) idx = defaultIndex(progressiveOnly = attempt >= 2)
                _state.value = _state.value.copy(info = info)
                play(idx, resumeAt)
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(loading = false, error = Errors.video(e, item))
                ProblemLog.failure(ProblemLogFormat.KIND_LOAD, "โหลดวิดีโอใหม่ (หลังเล่นสะดุด)", e, item.url)
            }
        }
    }

    const val AUTO = Int.MAX_VALUE
    private fun metered(): Boolean = runCatching {
        (app.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).isActiveNetworkMetered
    }.getOrDefault(false)

    private fun defaultIndex(progressiveOnly: Boolean = false): Int {
        // Settings > การเล่น: default height on Wi-Fi / mobile data (0 = อัตโนมัติ)
        val want = if (metered()) Prefs.qualityMobile else Prefs.qualityWifi
        if (want > 0) {
            qualities.indexOfLast { it.height in 1..want }.takeIf { it >= 0 }?.let { return it }
            qualities.indexOfFirst { it.height in 1 until AUTO }.takeIf { it >= 0 }?.let { return it }
        }
        if (!progressiveOnly) qualities.indexOfFirst { it.height == AUTO }.takeIf { it >= 0 }?.let { return it }
        return qualities.indexOfLast { it.height in 1..720 }.takeIf { it >= 0 } ?: 0
    }

    private fun savePosition() {
        val it = _state.value.item ?: return
        if (live || noResume() || qualities.isEmpty() || player.playbackState == Player.STATE_ENDED) return
        val pos = player.currentPosition
        val dur = player.duration.coerceAtLeast(0)
        if (pos > 0) scope.launch(dbIo) { History.updatePosition(it.url, pos, dur) }
    }

    /** Video ended: cancel the countdown, rewind and play. Returns false when it has not ended. */
    fun replayIfEnded(): Boolean {
        if (player.playbackState != Player.STATE_ENDED) return false
        cancelAutoplay()
        player.seekTo(0)
        player.play()
        return true
    }

    /** 6.3.9 shared link with t=: start [url] there once instead of at the resume point. */
    @Volatile private var startAt: Pair<String, Long>? = null
    fun requestStart(url: String, ms: Long) {
        val cur = _state.value
        if (cur.item?.url == url && cur.error == null && !cur.loading) { runCatching { player.seekTo(ms) }; return }
        startAt = url to ms
    }
    private fun takeStart(url: String): Long? = startAt?.takeIf { it.first == url }?.second.also { startAt = null }

    /** Start playing [item]; does nothing if it is already the current video. */
    fun open(item: VideoItem) {
        cancelAutoplay()
        PlayQueue.onOpen(item.url, item)
        if (_state.value.item?.url == item.url && _state.value.error == null) return
        _state.value.item?.let { if (it.url != item.url && !goingBack) { back.add(it); if (back.size > 50) back.removeAt(0) } }
        savePosition()
        loadJob?.cancel()
        retries = 0; offline = false; offlineUri = null
        player.stop(); player.clearMediaItems()
        qualities = emptyList(); current = -1; subtitles = emptyList(); audioTracks = emptyList(); currentAudio = null; live = false
        _news.value = false; setAudioOnly(false)
        _state.value = State(item = item, loading = true)
        runCatching { ContextCompat.startForegroundService(app, Intent(app, PlaybackService::class.java)) }
        loadJob = scope.launch {
            try {
                withContext(dbIo) { History.record(item) }
                val info = Repo.stream(item.url)
                live = info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM
                val short = item.shortForm || info.isShortFormContent || item.url.contains("/shorts/")
                val full = item.copy(
                    title = info.name.ifBlank { item.title }, channel = info.uploaderName ?: item.channel,
                    channelUrl = info.uploaderUrl ?: item.channelUrl, avatar = ChannelOwner.pickAvatar(info.uploaderAvatars.pick(88), info.uploaderUrl, item.avatar, item.channelUrl),
                    thumb = item.thumb ?: info.thumbnails.pick(360), durationSec = if (info.duration > 0) info.duration else item.durationSec,
                    live = live, shortForm = short,
                )
                _news.value = NewsWatch.isNewsStream(info)
                withContext(dbIo) {
                    History.updateMeta(item.url, full.channelUrl, full.avatar, full.durationSec, full.title, shortForm = short)
                    NewsCategory.record(item.url, full.channelUrl, runCatching { info.category }.getOrNull())
                    if (noResume()) History.updatePosition(item.url, 0, 0) // no resume point / red bar for news
                }
                qualities = buildQualities(info)
                // the extractor now lists only TTML links; YouTube serves the same captions as WebVTT with fmt=vtt
                subtitles = info.subtitles.filter { it.isUrl && (it.format == MediaFormat.VTT || (it.format == MediaFormat.TTML && it.content.contains("fmt=ttml"))) }
                    .distinctBy { it.languageTag + it.isAutoGenerated }.sortedBy { it.isAutoGenerated }
                _state.value = State(item = full, info = info, loading = qualities.isNotEmpty())
                if (qualities.isEmpty()) {
                    val future = info.uploadDate?.offsetDateTime()?.isAfter(OffsetDateTime.now()) == true
                    val it2 = if (future) full.copy(upcoming = true, scheduledEpochMs = info.uploadDate!!.instant.toEpochMilli()) else full
                    _state.value = _state.value.copy(loading = false, error = Errors.video(ContentNotAvailableException("no streams"), it2))
                    ProblemLog.failure(ProblemLogFormat.KIND_LOAD, "เปิดวิดีโอ: ไม่มีสตรีมให้เล่น", null, item.url)
                    app.stopService(Intent(app, PlaybackService::class.java))
                    return@launch
                }
                Availability.clear(item.url)
                val def = defaultIndex()
                val saved = if (live || noResume()) 0 else withContext(dbIo) { History.position(item.url) }
                val durMs = full.durationSec * 1000
                play(def, SharedStart.pick(takeStart(item.url), live, durMs) ?: WatchProgress.resumeAt(saved, durMs))
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(loading = false, error = Errors.video(e, item))
                ProblemLog.failure(ProblemLogFormat.KIND_LOAD, "เปิดวิดีโอ", e, item.url)
                if (!StreamRecovery.isNetworkFailure(e)) app.stopService(Intent(app, PlaybackService::class.java))
                onUnavailable(item, Availability.kindFromError(e))
            }
        }
    }

    /** Remember a deleted / private video; while playing a playlist, move on to the next one. */
    private fun onUnavailable(item: VideoItem, kind: Int) {
        if (kind == Availability.OK) return
        Availability.mark(item.url, kind)
        if (PlayQueue.active && PlayQueue.peekNext() != null) handler.postDelayed({
            if (_state.value.item?.url == item.url && _state.value.error != null) next()
        }, 1500)
    }

    fun play(index: Int, positionMs: Long) {
        val st = _state.value
        val item = st.item ?: return
        current = index
        _state.value = st.copy(loading = true, error = null)
        val tb = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (Prefs.ccEnabled) {
            tb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            Prefs.ccLanguage.trim().takeIf { it.isNotEmpty() }?.let { tb.setPreferredTextLanguage(it) }
        } else tb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        player.trackSelectionParameters = tb.build()
        val main = qualities[index].build()
        val subs = if (live) emptyList() else subtitles.map { s ->
            val name = runCatching { Locale.forLanguageTag(s.languageTag).getDisplayName(Locale("th")) }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: s.displayLanguageName
            val url = if (s.format == MediaFormat.TTML) s.content.replace("fmt=ttml", "fmt=vtt") else s.content
            val cfg = MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(url))
                .setMimeType(MimeTypes.TEXT_VTT).setLanguage(s.languageTag)
                .setLabel(if (s.isAutoGenerated) "$name (สร้างอัตโนมัติ)" else name).build()
            SingleSampleMediaSource.Factory(dsFactory).createMediaSource(cfg, C.TIME_UNSET)
        } + if (!offline) emptyList() else localSubs.map { s ->
            // 6.3.9: captions saved with the download
            val cfg = MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(s.file)).setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(s.track.tag).setLabel(Captions.label(s.track.tag, s.track.auto)).build()
            SingleSampleMediaSource.Factory(com.google.android.exoplayer2.upstream.DefaultDataSource.Factory(app)).createMediaSource(cfg, C.TIME_UNSET)
        }
        player.setMediaSource(if (subs.isEmpty()) main else MergingMediaSource(true, main, *subs.toTypedArray()), positionMs)
        player.playlistMetadata = MediaMetadata.Builder().setTitle(item.title).setArtist(item.channel).build()
        player.prepare()
        player.playWhenReady = true
    }

    fun retry() {
        val it = _state.value.item ?: return
        if (offline && isOnline()) { open(it); return }
        val u = offlineUri
        if (offline && u != null) openFile(it, u) else { _state.value = _state.value.copy(error = "x"); open(it) }
    }

    fun isOnline(): Boolean {
        val cm = app.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        return if (android.os.Build.VERSION.SDK_INT >= 23) {
            val n = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(n) ?: return false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } else {
            @Suppress("DEPRECATION")
            cm.activeNetworkInfo?.isConnected == true
        }
    }

    /** Play a downloaded file (คลังวิดีโอ > การดาวน์โหลด) with the same player, offline. */
    fun openFile(item: VideoItem, uri: android.net.Uri) {
        PlayQueue.onOpen(item.url, item)
        savePosition()
        loadJob?.cancel()
        retries = 0
        player.stop(); player.clearMediaItems()
        offline = true; offlineUri = uri
        live = false; subtitles = emptyList(); audioTracks = emptyList(); currentAudio = null
        localSubs = runCatching { SubtitleFiles.local(app, item.url) }.getOrDefault(emptyList())
        _news.value = News.isNews(item); setAudioOnly(false)
        cancelAutoplay()
        val factory = ProgressiveMediaSource.Factory(com.google.android.exoplayer2.upstream.DefaultDataSource.Factory(app))
        qualities = listOf(Quality("ไฟล์ที่ดาวน์โหลด", 0) { factory.createMediaSource(MediaItem.fromUri(uri)) })
        current = 0
        _state.value = State(item = item, loading = true)
        runCatching { ContextCompat.startForegroundService(app, Intent(app, PlaybackService::class.java)) }
        loadJob = scope.launch {
            val saved = withContext(dbIo) { History.record(item); if (noResume()) 0L else History.position(item.url) }
            play(0, WatchProgress.resumeAt(saved, item.durationSec * 1000))
        }
    }

    fun close() {
        SleepTimer.clear()
        cancelAutoplay()
        savePosition()
        back.clear()
        PlayQueue.clear()
        offline = false; offlineUri = null
        audioTracks = emptyList(); currentAudio = null
        _news.value = false; setAudioOnly(false)
        loadJob?.cancel()
        player.stop(); player.clearMediaItems()
        qualities = emptyList(); current = -1
        _state.value = State()
        app.stopService(Intent(app, PlaybackService::class.java))
    }

    /** Called when the whole app goes to / comes back from the background (home, screen off). */
    fun onAppVisible(visible: Boolean) {
        if (visible == appVisible) return
        appVisible = visible
        if (_state.value.item == null) return
        if (!visible && !Prefs.background) { player.pause(); return }
        applyVideoTrack()
    }

    /** Audio-only on/off (6.3.8 news button); a new video always starts with picture. */
    fun setAudioOnly(on: Boolean) {
        if (_audioOnly.value == on) return
        _audioOnly.value = on
        if (playerCreated) applyVideoTrack()
    }

    /** Video track off while the app is hidden (background play) or in audio-only mode. */
    private fun applyVideoTrack() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !appVisible || _audioOnly.value).build()
    }

    fun setAudioTrack(id: String) {
        val track = audioTracks.firstOrNull { it.id == id } ?: return
        if (track.id == currentAudio?.id) return
        currentAudio = track
        track.language?.let { Prefs.audioLanguage = it }
        val info = _state.value.info ?: return
        val pos = player.currentPosition.coerceAtLeast(0)
        val label = qualities.getOrNull(current)?.label
        qualities = buildQualities(info)
        if (qualities.isEmpty()) return
        var idx = qualities.indexOfFirst { it.label == label }
        if (idx < 0) idx = defaultIndex()
        play(idx, pos)
    }

    private fun buildQualities(info: StreamInfo): List<Quality> {
        val r = StreamSources.build(info, dsFactory, currentAudio, Prefs.audioLanguage)
        audioTracks = r.audioTracks
        currentAudio = r.currentAudio
        return r.qualities
    }
}
