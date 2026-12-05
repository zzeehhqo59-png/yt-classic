package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features635Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun kt(name: String) = File(main, "java/com/bear/ytclassic/$name").readText()

    private fun req(shorts: Boolean, expanded: Boolean, fullscreen: Boolean, leaving: Boolean = false) =
        TabOrientation.requested(shorts, expanded, fullscreen, leaving)

    @Test fun shortsTabStaysPortraitWithoutWatchLayer() {
        assertEquals(TabOrientation.PORTRAIT, req(true, false, false))
        assertEquals(TabOrientation.PORTRAIT, req(true, false, true)) // mini-player / no overlay: still locked
    }

    @Test fun shortsTabWithWatchLayerKeepsFullscreenToggle() {
        assertEquals(TabOrientation.PORTRAIT, req(true, true, false))
        assertEquals(TabOrientation.LANDSCAPE, req(true, true, true))
        assertEquals(TabOrientation.PORTRAIT, req(true, true, true, leaving = true))
    }

    @Test fun closingOrMinimizingWatchLayerOnShortsReappliesPortrait() {
        assertEquals(TabOrientation.PORTRAIT, req(true, false, false, leaving = true))
        assertEquals(TabOrientation.PORTRAIT, req(true, false, false))
    }

    @Test fun otherTabsKeepAutoRotateAndWatchFullscreen() {
        assertEquals(TabOrientation.DEFAULT, req(false, false, false))
        assertEquals(TabOrientation.DEFAULT, req(false, true, false)) // expanded, not fullscreen: auto-rotate
        assertEquals(TabOrientation.LANDSCAPE, req(false, true, true))
        assertEquals(TabOrientation.PORTRAIT, req(false, true, true, leaving = true)) // back / toggle off
        assertEquals(TabOrientation.DEFAULT, req(false, false, false, leaving = false)) // hide/minimize
    }

    @Test fun switchingToShortsFromFullscreenExitsLandscape() {
        assertEquals(TabOrientation.PORTRAIT, req(true, true, false, leaving = true))
        assertEquals(TabOrientation.PORTRAIT, req(true, false, false, leaving = true))
    }

    @Test fun wiring() {
        val mainKt = kt("MainActivity.kt")
        assertTrue(mainKt.contains("applyTabOrientation()")) // onResume + onCreate + onNewIntent
        assertTrue(mainKt.contains("fun isShortsTabVisible()"))
        assertTrue(mainKt.contains("fun applyTabOrientation"))
        val show = mainKt.substringAfter("private fun show(id: Int)").substringBefore("fun isShortsTabVisible")
        assertTrue(show.contains("applyChrome(id, exitWatchFullscreen = true)"))
        assertTrue(mainKt.contains("applyTabOrientation(exitWatchFullscreen = exitWatchFullscreen && c.shorts)"))
        val resume = mainKt.substringAfter("override fun onResume()").substringBefore("override fun onNewIntent")
        assertTrue(resume.contains("applyTabOrientation()"))
        val w = kt("WatchLayer.kt")
        assertTrue(w.contains("fun syncOrientation("))
        assertFalse("WatchLayer must not leave Shorts unlocked", w.contains("SCREEN_ORIENTATION_UNSPECIFIED"))
        assertTrue(w.contains("TabOrientation.requested"))
        val hide = w.substringAfter("private fun hide(").substringBefore("fun onBack(")
        assertTrue(hide.contains("syncOrientation()"))
        val back = w.substringAfter("fun onBack()").substringBefore("fun showQueueSheet")
        assertTrue(back.contains("leavingLandscape = true"))
        val toggle = w.substringAfter("private fun toggleFullscreen()").substringBefore("private fun wantsPlay")
        assertTrue(toggle.contains("syncOrientation(fullscreen"))
        assertFalse(kt("ShortsActivity.kt").contains("TabOrientation")) // already portrait-locked in the manifest
        assertTrue(kt("ShortsActivity.kt").contains("SCREEN_ORIENTATION_PORTRAIT"))
    }

    @Test fun versionIs635() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        val code = Regex("versionCode = (\\d+)").find(g)!!.groupValues[1].toInt()
        assertTrue(code >= 7035)
    }
}
