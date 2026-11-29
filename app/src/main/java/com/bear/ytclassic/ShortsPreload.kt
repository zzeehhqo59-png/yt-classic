package com.bear.ytclassic

/**
 * ExoPlayer 2.19 [com.google.android.exoplayer2.ExoPlayer.stop] leaves
 * playWhenReady true and only moves the state to IDLE. A later [prepare]
 * then calls AudioFocusManager with STATE_BUFFERING and that leftover
 * playWhenReady, which requests AUDIOFOCUS_GAIN and can pause the other
 * Shorts player (also created with handleAudioFocus = true).
 */
object ShortsPreload {
    /** Preload / retired players must prepare with playWhenReady false. */
    fun playWhenReadyBeforePrepare(isVisiblePlayer: Boolean): Boolean = isVisiblePlayer
}
