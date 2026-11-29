package com.bear.ytclassic

/**
 * Pure inset math for the Shorts top bar. The 6.0.16 bug was that the activity
 * root called [View.padForSystemBars] and always returned CONSUMED, so the
 * shortsTopBar listener never saw a status-bar inset (tab path). When the root
 * skips its top pad, the leftover top inset must be passed to children.
 */
object ShortsInsets {
    data class Sides(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

    /** XML base padding plus the status bar / display-cutout top inset. */
    fun topPadding(basePadPx: Int, statusBarPx: Int, cutoutTopPx: Int): Int =
        basePadPx + maxOf(statusBarPx, cutoutTopPx, 0)

    /**
     * Insets still available to children after the root has applied [applied]
     * as its own padding. A consumed side is 0.
     */
    fun leftover(available: Sides, applied: Sides) = Sides(
        left = (available.left - applied.left).coerceAtLeast(0),
        top = (available.top - applied.top).coerceAtLeast(0),
        right = (available.right - applied.right).coerceAtLeast(0),
        bottom = (available.bottom - applied.bottom).coerceAtLeast(0),
    )
}
