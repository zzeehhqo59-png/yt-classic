package com.bear.ytclassic

import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope

/** Full-screen Shorts player. Back returns to the previous screen. Not a [YtActivity] so the mini-player stays off. */
class ShortsActivity : AppCompatActivity() {
    private var controller: ShortsController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        try {
            setContentView(R.layout.shorts_feed)
            setupWindow()
            val items = ShortsSession.items
            if (items.isEmpty()) { finish(); return }
            val root = findViewById<View>(R.id.shortsRoot)
            val c = ShortsController(root, lifecycleScope)
            c.attachWindow(window)
            c.load(items, ShortsSession.index, ShortsSession.pager)
            controller = c
            onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { finish() }
            })
        } catch (e: Throwable) {
            showSafeError()
        }
    }

    override fun onResume() {
        super.onResume()
        ShortsPlayback.setActive(true)
        controller?.onResume()
    }

    override fun onPause() {
        controller?.onPause()
        if (isFinishing) ShortsPlayback.setActive(false)
        super.onPause()
    }

    override fun onDestroy() {
        controller?.release()
        if (isFinishing) ShortsPlayback.unbind()
        controller = null
        super.onDestroy()
    }

    private fun showSafeError() {
        runCatching { setContentView(ShortsCrashGuard.errorView(this)) }
    }

    private fun setupWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.show(WindowInsetsCompat.Type.statusBars())
        c.hide(WindowInsetsCompat.Type.navigationBars())
        c.isAppearanceLightStatusBars = false
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        window.statusBarColor = 0x00000000
        window.navigationBarColor = 0x00000000
    }
}
