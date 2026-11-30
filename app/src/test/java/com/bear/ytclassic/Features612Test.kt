package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features612Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()

    private val slop = 16
    private val fling = 1000

    private fun decide(
        dx: Float,
        dy: Float,
        vy: Float = 0f,
        landscape: Boolean = false,
        enabled: Boolean = true,
        minFling: Int = fling,
    ) = SwipeFullscreen.decide(dx, dy, vy, slop, minFling, landscape, enabled)

    @Test fun tapsAndHorizontalSwipesDoNothing() {
        assertEquals(SwipeFullscreen.Action.NONE, decide(0f, 0f, 5000f))
        assertEquals(SwipeFullscreen.Action.NONE, decide(2f, -20f, 2000f)) // under slop * 2.5
        assertEquals(SwipeFullscreen.Action.NONE, decide(200f, -80f, 2000f)) // not vertical enough
        assertEquals(SwipeFullscreen.Action.NONE, decide(0f, -50f, 200f, minFling = 1000)) // short + slow
    }

    @Test fun portraitSwipeUpEntersAndDownDoesNot() {
        assertEquals(SwipeFullscreen.Action.ENTER, decide(0f, -80f, 2000f, landscape = false))
        assertEquals(SwipeFullscreen.Action.ENTER, decide(10f, -120f, 0f, landscape = false)) // slow but long
        assertEquals(SwipeFullscreen.Action.NONE, decide(0f, 80f, 2000f, landscape = false))
        assertEquals(SwipeFullscreen.Action.NONE, decide(0f, -80f, 2000f, enabled = false))
    }

    @Test fun landscapeSwipeDownExitsAndUpDoesNot() {
        assertEquals(SwipeFullscreen.Action.EXIT, decide(0f, 80f, 2000f, landscape = true))
        assertEquals(SwipeFullscreen.Action.EXIT, decide(-8f, 120f, 0f, landscape = true))
        assertEquals(SwipeFullscreen.Action.NONE, decide(0f, -80f, 2000f, landscape = true))
        assertEquals(SwipeFullscreen.Action.NONE, decide(0f, 80f, 2000f, landscape = true, enabled = false))
    }

    @Test fun settingsDefaultOnAndWiring() {
        val db = src("java/com/bear/ytclassic/Db.kt")
        assertTrue(db.contains("""b("swipe_fullscreen", true)"""))
        val settings = src("java/com/bear/ytclassic/SettingsActivity.kt") + src("java/com/bear/ytclassic/SettingsPages.kt")
        assertTrue(settings.contains("ปัดขึ้น/ลงเพื่อสลับเต็มจอ"))
        val ctl = src("java/com/bear/ytclassic/WatchControls.kt")
        assertTrue(ctl.contains("SwipeFullscreen"))
        assertTrue(ctl.contains("toggleFullscreen"))
        assertTrue(ctl.contains("setIsLongpressEnabled(false)"))
        val mini = src("java/com/bear/ytclassic/WatchMinimize.kt")
        assertTrue(mini.contains("!isLandscape()"))
        assertTrue(mini.contains("fun canDrag()"))
        val gradle = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
    }
}
