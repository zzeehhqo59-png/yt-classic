package com.bear.ytclassic

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomnavigation.BottomNavigationView

/**
 * Shorts player opened from search / a channel / history when the MainActivity
 * Shorts tab is not the right host (would clear the back stack). Same chrome
 * and bottom nav as the Shorts tab. Back finishes to the previous screen.
 * Not a [YtActivity] so the mini-player stays off.
 */
class ShortsActivity : AppCompatActivity() {
    private var controller: ShortsController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        try {
            setContentView(R.layout.shorts_host)
            setupWindow()
            findViewById<View>(R.id.shortsHost).padForSystemBars(top = { false })
            bindBottomNav()
            val session = ShortsSession.take() ?: ShortsSession.current() ?: run { finish(); return }
            val root = findViewById<View>(R.id.shortsRoot)
            val c = ShortsController(root, lifecycleScope)
            c.attachWindow(window)
            c.load(session.items, session.index, session.pager, fromSession = true)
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

    private fun bindBottomNav() {
        val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
        nav.menu.findItem(R.id.nav_shorts)?.isVisible = Prefs.showShortsTab
        nav.selectedItemId = R.id.nav_shorts
        nav.setOnItemSelectedListener { item ->
            if (item.itemId == R.id.nav_shorts) true
            else {
                goMain(item.itemId)
                true
            }
        }
    }

    private fun goMain(itemId: Int) {
        val tab = when (itemId) {
            R.id.nav_home -> "home"
            R.id.nav_subs -> "subs"
            R.id.nav_library -> "library"
            else -> "shorts"
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra("tab", tab)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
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
        c.show(WindowInsetsCompat.Type.navigationBars())
        c.isAppearanceLightStatusBars = false
        c.isAppearanceLightNavigationBars = !isNight()
        window.statusBarColor = 0xFF000000.toInt()
        window.navigationBarColor = ContextCompat.getColor(this, R.color.bg)
    }
}
