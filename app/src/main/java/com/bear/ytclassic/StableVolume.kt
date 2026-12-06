package com.bear.ytclassic

import android.media.audiofx.DynamicsProcessing
import android.os.Build
import androidx.annotation.RequiresApi
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.analytics.AnalyticsListener

/** 6.3.9 ปรับเสียงให้คงที่: starting values (not tuned by ear yet; see the proposal). */
object StableVolumeParams {
    const val MIN_API = 28
    const val RATIO = 3f
    const val THRESHOLD_DB = -24f
    const val KNEE_DB = 6f
    const val ATTACK_MS = 10f
    const val RELEASE_MS = 250f
    /** Make-up gain after compression so quiet parts come up. */
    const val POST_GAIN_DB = 6f
    const val LIMITER_DB = -2f
    const val LIMITER_RATIO = 10f
    fun supported(sdk: Int) = sdk >= MIN_API
    fun shouldAttach(enabled: Boolean, sdk: Int, session: Int) = enabled && supported(sdk) && session > 0
}

/** One DynamicsProcessing (compressor + limiter) on the main player's audio session; any failure turns it off quietly. */
object StableVolume {
    private var player: ExoPlayer? = null
    private var effect: Any? = null   // DynamicsProcessing (API 28+)
    private var session = 0

    fun supported() = StableVolumeParams.supported(Build.VERSION.SDK_INT)

    fun bind(p: ExoPlayer) {
        player = p
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioSessionIdChanged(eventTime: AnalyticsListener.EventTime, audioSessionId: Int) { apply(audioSessionId) }
        })
        apply(runCatching { p.audioSessionId }.getOrDefault(0))
    }

    /** Settings switch changed. */
    fun refresh() { apply(runCatching { player?.audioSessionId }.getOrNull() ?: 0) }

    @Synchronized
    private fun apply(newSession: Int) {
        val want = StableVolumeParams.shouldAttach(runCatching { Prefs.stableVolume }.getOrDefault(false), Build.VERSION.SDK_INT, newSession)
        if (want && effect != null && session == newSession) return
        release()
        if (!want || Build.VERSION.SDK_INT < 28) return
        try {
            effect = create(newSession); session = newSession
        } catch (e: Throwable) {
            effect = null; session = 0
            ProblemLog.failure(ProblemLogFormat.KIND_PLAY, "ปรับเสียงให้คงที่ใช้ไม่ได้ในเครื่องนี้", e)
        }
    }

    private fun release() {
        val e = effect ?: return
        effect = null; session = 0
        if (Build.VERSION.SDK_INT >= 28) runCatching { (e as DynamicsProcessing).release() }
    }

    @RequiresApi(28)
    private fun create(sessionId: Int): DynamicsProcessing {
        val cfg = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
            false, 0, true, 1, false, 0, true).build()
        val dp = DynamicsProcessing(0, sessionId, cfg)
        with(StableVolumeParams) {
            dp.setMbcBandAllChannelsTo(0, DynamicsProcessing.MbcBand(true, 20_000f, ATTACK_MS, RELEASE_MS, RATIO, THRESHOLD_DB,
                KNEE_DB, -90f, 1f, 0f, POST_GAIN_DB))
            dp.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, LIMITER_RATIO, LIMITER_DB, 0f))
        }
        dp.enabled = true
        return dp
    }
}
