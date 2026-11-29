package com.bear.ytclassic

import android.app.Activity
import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** Draw behind the system bars (Android 15 forces this for targetSdk 35) on every Android version. */
fun Activity.edgeToEdge(lightBars: Boolean) {
    installNoActivityTransitions()
    WindowCompat.setDecorFitsSystemWindows(window, false)
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
    }
    val light = lightBars && !isNight()
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = light
        isAppearanceLightNavigationBars = light
    }
}

fun android.content.Context.isNight() =
    (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES

/**
 * Pads this view by the status bar / navigation bar / cutout insets.
 * [enabled] lets the watch page drop the padding while fullscreen.
 * When [top] is false (Shorts tab), the top inset is left for children — do not
 * CONSUME it or shortsTopBar will sit under the status bar.
 */
fun View.padForSystemBars(enabled: () -> Boolean = { true }, top: () -> Boolean = { true }) {
    val l = paddingLeft; val t = paddingTop; val r = paddingRight; val b = paddingBottom
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val types = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        if (!enabled()) {
            v.setPadding(l, t, r, b)
            return@setOnApplyWindowInsetsListener insets
        }
        val bars = insets.getInsets(types)
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
        val applyTop = if (top()) bars.top else 0
        v.setPadding(l + bars.left, t + applyTop, r + bars.right, b + maxOf(bars.bottom, ime.bottom))
        val leftover = ShortsInsets.leftover(
            ShortsInsets.Sides(bars.left, bars.top, bars.right, bars.bottom),
            ShortsInsets.Sides(bars.left, applyTop, bars.right, bars.bottom),
        )
        WindowInsetsCompat.Builder(insets)
            .setInsets(types, Insets.of(leftover.left, leftover.top, leftover.right, leftover.bottom))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
            .build()
    }
    ViewCompat.requestApplyInsets(this)
}
