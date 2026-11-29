package com.bear.ytclassic

import android.util.Log
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.Player

/** Lightweight Shorts pause-reason logs (Log.d only). Tag: ShortsDbg */
internal object ShortsDbg {
    const val TAG = "ShortsDbg"

    fun reason(r: Int): String = when (r) {
        Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "USER_REQUEST(1)"
        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "AUDIO_FOCUS_LOSS(2)"
        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "AUDIO_BECOMING_NOISY(3)"
        Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "REMOTE(4)"
        Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "END_OF_MEDIA_ITEM(5)"
        Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "SUPPRESSED_TOO_LONG(6)"
        else -> "reason=$r"
    }

    fun log(msg: String) { Log.d(TAG, msg) }

    fun attach(player: ExoPlayer, role: () -> String, url: () -> String?) {
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) return
                log(role() + " paused reason=" + reason(reason) + " url=" + url())
            }
        })
    }
}
