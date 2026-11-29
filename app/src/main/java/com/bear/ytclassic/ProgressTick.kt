package com.bear.ytclassic

import com.google.android.exoplayer2.Player

/** When the watch / mini-player progress bar should keep moving, and how often. Pure, for unit tests. */
object ProgressTick {
    const val INTERVAL_MS = 250L

    /** Ticks while the player is actually moving the position; stops when paused, ended, idle or stopped. */
    fun shouldTick(isPlaying: Boolean, playbackState: Int): Boolean =
        isPlaying && (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)
}
