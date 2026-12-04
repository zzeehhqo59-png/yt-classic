package com.bear.ytclassic

import android.view.KeyEvent
import com.google.android.exoplayer2.Player

/**
 * Media-session rules for the shared player after a video ends.
 * MediaSessionConnector maps STATE_ENDED to STOPPED, which many headsets and
 * lock screens treat as "finished" and never send PLAY. We report ENDED as
 * READY + not playing (PAUSED with ACTION_PLAY) so PLAY reaches [PlaybackButtons].
 */
object MediaEnded {
    fun reportState(real: Int): Int = if (real == Player.STATE_ENDED) Player.STATE_READY else real

    fun reportPlayWhenReady(realState: Int, playWhenReady: Boolean): Boolean =
        if (realState == Player.STATE_ENDED) false else playWhenReady

    /** Headset / car PLAY after the process died resumes only a video played this recently. */
    const val RESUME_WINDOW_MS = 60 * 60_000L

    /**
     * Foreground while playing. Paused / ended: Android 14+ keeps it (its notification is swipeable anyway);
     * Android 13 and lower drop out of the foreground so the paused notification can be swiped away.
     */
    fun keepForeground(hasItem: Boolean, ongoing: Boolean, sdk: Int): Boolean = ongoing || (hasItem && sdk >= 34)

    /** A START_STICKY restart (null intent) with nothing loaded must not post an empty notification. */
    fun stopOnRestart(intentNull: Boolean, hasItem: Boolean): Boolean = intentNull && !hasItem

    fun isRecent(lastPlayedAt: Long, now: Long, window: Long = RESUME_WINDOW_MS): Boolean =
        lastPlayedAt > 0 && now >= lastPlayedAt && now - lastPlayedAt <= window

    /** Keys that may restart the last video after the app process was killed. */
    fun isResumeKey(keyCode: Int, action: Int): Boolean =
        action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY ||
            keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || keyCode == KeyEvent.KEYCODE_HEADSETHOOK)

    /** Most recent regular (non-Shorts, non-live) video from history. */
    fun lastItem(recent: List<VideoItem>): VideoItem? =
        recent.firstOrNull { it.url.isNotEmpty() && it.kind == 0 && !it.isShortClip() && !it.live }
}
