package com.bear.ytclassic

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/** Host screens that can show the watch overlay and the mini bar, and that may enter PiP. */
open class YtActivity : AppCompatActivity() {
    /** [miniBar] false: a screen without the mini bar (Settings: it must not cover the settings rows). */
    fun attachPlayerUi(miniBar: Boolean = true) {
        WatchLayer.attach(this)
        if (miniBar) MiniPlayerBar.attach(this)
        ScreenAwake.bind(this)
    }

    override fun onStart() { super.onStart(); DlNetwork.onScreenStart(this) }
    override fun onStop() { DlNetwork.onScreenStop(this); super.onStop() }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        WatchLayer.of(this)?.onUserLeaveHint()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        WatchLayer.of(this)?.onPipChanged(isInPictureInPictureMode, newConfig)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        WatchLayer.of(this)?.onConfig(newConfig)
    }

    override fun startActivity(intent: Intent, options: Bundle?) {
        WatchLayer.of(this)?.onLeavingForOtherScreen()
        super.startActivity(intent, options)
    }
}
