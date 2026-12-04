package com.bear.ytclassic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Headset / Bluetooth media button when no session is alive: start [PlaybackService] to resume. */
class MediaButtonResume : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MEDIA_BUTTON) return
        val svc = Intent(context, PlaybackService::class.java).setAction(Intent.ACTION_MEDIA_BUTTON).putExtras(intent)
        runCatching { ContextCompat.startForegroundService(context, svc) }
    }
}
