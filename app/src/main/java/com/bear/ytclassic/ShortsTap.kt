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

    const val SETTLE_DEBOUNCE_MS = 400L

    fun onConfirmedTap(
        isCurrentPage: Boolean,
        pagerLeftIdleDuringPointer: Boolean,
        cancelled: Boolean,
        travelPx: Float,
        touchSlopPx: Float,
        chromeHidden: Boolean,
        pageChangedSinceDown: Boolean = false,
        msSincePageSelected: Long = SETTLE_DEBOUNCE_MS,
    ): Action {
        if (!isCurrentPage) return Action.Ignore
        if (cancelled || pagerLeftIdleDuringPointer || pageChangedSinceDown) return Action.Ignore
        if (travelPx > touchSlopPx) return Action.Ignore
        if (msSincePageSelected < SETTLE_DEBOUNCE_MS) return Action.Ignore
        if (chromeHidden) return Action.RestoreChrome
        return Action.TogglePlay
    }

    /** While the clip shows an error, any still tap on the current page retries it (no double-tap wait). */
    fun retryOnTap(errorShowing: Boolean, isCurrentPage: Boolean, cancelled: Boolean, travelPx: Float, touchSlopPx: Float): Boolean =
        errorShowing && isCurrentPage && !cancelled && travelPx <= touchSlopPx

    fun travel(dx: Float, dy: Float): Float =
        kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
}
