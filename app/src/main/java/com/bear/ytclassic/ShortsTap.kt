package com.bear.ytclassic

/**
 * Decides what a confirmed single-tap on a Shorts page should do.
 *
 * ViewPager2 intercepts the vertical MOVE of a swipe, so the page's
 * GestureDetector often never sees the drag. ~300ms later (the double-tap
 * timeout) [android.view.GestureDetector] still fires onSingleTapConfirmed.
 * [ShortsPlayback.togglePlay] then pauses the *current* (already swapped)
 * player — the next clip "plays briefly, then pauses by itself".
 */
object ShortsTap {
    enum class Action { TogglePlay, RestoreChrome, Ignore }

    fun onConfirmedTap(
        isCurrentPage: Boolean,
        pagerLeftIdleDuringPointer: Boolean,
        cancelled: Boolean,
        travelPx: Float,
        touchSlopPx: Float,
        chromeHidden: Boolean,
    ): Action {
        if (!isCurrentPage) return Action.Ignore
        if (cancelled || pagerLeftIdleDuringPointer) return Action.Ignore
        if (travelPx > touchSlopPx) return Action.Ignore
        if (chromeHidden) return Action.RestoreChrome
        return Action.TogglePlay
    }

    fun travel(dx: Float, dy: Float): Float =
        kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
}
