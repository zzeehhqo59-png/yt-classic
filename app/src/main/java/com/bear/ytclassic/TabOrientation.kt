package com.bear.ytclassic

import android.content.pm.ActivityInfo

/**
 * MainActivity orientation. The Shorts tab stays portrait (same as ShortsActivity), even when
 * system auto-rotate is on. A WatchLayer opened over Shorts may still go landscape via its
 * own fullscreen toggle; when it closes or is minimized the portrait lock comes back. Other
 * tabs keep the previous auto-rotate behaviour ([DEFAULT] = UNSPECIFIED).
 *
 * Switching onto the Shorts tab while a video is fullscreen must exit fullscreen ([leavingLandscape]).
 * Leaving landscape on a non-Shorts tab also uses portrait so the video actually leaves landscape
 * while the phone is still tilted (UNSPECIFIED would stay landscape).
 */
object TabOrientation {
    const val DEFAULT = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    const val PORTRAIT = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    const val LANDSCAPE = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

    /**
     * @param shortsTab the Shorts tab is the current MainActivity tab
     * @param watchExpanded the full WatchLayer (not the mini bar) is open over it
     * @param watchFullscreen the WatchLayer is in, or is requesting, landscape fullscreen
     * @param leavingLandscape exit landscape (back, toggle off, or switch to the Shorts tab)
     */
    fun requested(
        shortsTab: Boolean,
        watchExpanded: Boolean,
        watchFullscreen: Boolean,
        leavingLandscape: Boolean = false,
    ): Int = when {
        watchExpanded && watchFullscreen && !leavingLandscape -> LANDSCAPE
        shortsTab || leavingLandscape -> PORTRAIT
        else -> DEFAULT
    }
}
