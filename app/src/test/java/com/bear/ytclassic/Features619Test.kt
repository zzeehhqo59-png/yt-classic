package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features619Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()
    private fun gradleText(): String {
        val dir = File(".").canonicalFile
        val a = File(dir, "build.gradle.kts")
        val b = File(dir.parentFile, "build.gradle.kts")
        return when {
            a.exists() -> a.readText()
            b.exists() -> b.readText()
            else -> error("build.gradle.kts not found")
        }
    }

    @Test fun confirmedTapIgnoredAfterPageChangeOrSettleWindow() {
        val slop = 16f
        // Successful swipe: page already changed before the ~300ms confirm.
        assertEquals(
            ShortsTap.Action.Ignore,
            ShortsTap.onConfirmedTap(
                isCurrentPage = true,
                pagerLeftIdleDuringPointer = false,
                cancelled = false,
                travelPx = 0f,
                touchSlopPx = slop,
                chromeHidden = false,
                pageChangedSinceDown = true,
                msSincePageSelected = 5_000L,
            ),
        )
        // Confirm arrives just after onPageSelected (plays briefly, then pauses).
        assertEquals(
            ShortsTap.Action.Ignore,
            ShortsTap.onConfirmedTap(
                isCurrentPage = true,
                pagerLeftIdleDuringPointer = false,
                cancelled = false,
                travelPx = 0f,
                touchSlopPx = slop,
                chromeHidden = false,
                pageChangedSinceDown = false,
                msSincePageSelected = 200L,
            ),
        )
        // Clean idle tap after the window still toggles play.
        assertEquals(
            ShortsTap.Action.TogglePlay,
            ShortsTap.onConfirmedTap(
                isCurrentPage = true,
                pagerLeftIdleDuringPointer = false,
                cancelled = false,
                travelPx = 0f,
                touchSlopPx = slop,
                chromeHidden = false,
                pageChangedSinceDown = false,
                msSincePageSelected = ShortsTap.SETTLE_DEBOUNCE_MS,
            ),
        )
    }

    @Test fun preloadPrepareClearsPlayWhenReady() {
        assertFalse(ShortsPreload.playWhenReadyBeforePrepare(isVisiblePlayer = false))
        assertTrue(ShortsPreload.playWhenReadyBeforePrepare(isVisiblePlayer = true))
        val playback = src("java/com/bear/ytclassic/ShortsPlayback.kt")
        assertTrue(playback.contains("playWhenReadyBeforePrepare(isVisiblePlayer = false)"))
        val adapter = src("java/com/bear/ytclassic/ShortsPagerAdapter.kt")
        assertTrue(adapter.contains("pageChangedSinceDown"))
        assertTrue(adapter.contains("msSincePageSelected"))
        assertTrue(adapter.contains("ShortsTap.travel(e.x - downX, e.y - downY)"))
        val gradle = gradleText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
    }
}
