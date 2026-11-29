package com.bear.ytclassic

import com.google.android.exoplayer2.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features610Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()

    @Test fun barTicksOnlyWhilePlaying() {
        assertTrue(ProgressTick.INTERVAL_MS in 200L..500L)
        assertTrue(ProgressTick.shouldTick(true, Player.STATE_READY))
        assertTrue(ProgressTick.shouldTick(true, Player.STATE_BUFFERING))
        assertFalse(ProgressTick.shouldTick(false, Player.STATE_READY))
        assertFalse(ProgressTick.shouldTick(false, Player.STATE_BUFFERING))
        assertFalse(ProgressTick.shouldTick(false, Player.STATE_ENDED))
        assertFalse(ProgressTick.shouldTick(false, Player.STATE_IDLE))
        assertFalse(ProgressTick.shouldTick(true, Player.STATE_ENDED))
        assertFalse(ProgressTick.shouldTick(true, Player.STATE_IDLE))
    }

    @Test fun openingTheWatchPageStartsTheTicker() {
        val show = src("java/com/bear/ytclassic/WatchLayer.kt").substringAfter("private fun show(").substringBefore("private fun hide(")
        assertTrue(show.contains("ctl.attach()"))
        val hide = src("java/com/bear/ytclassic/WatchLayer.kt").substringAfter("private fun hide(").substringBefore("fun onBack(")
        assertTrue(hide.contains("ctl.detach()"))
        val ctl = src("java/com/bear/ytclassic/WatchControls.kt")
        assertTrue(ctl.contains("lifecycleScope.launch"))
        assertTrue(ctl.contains("ProgressTick.INTERVAL_MS"))
        val mini = src("java/com/bear/ytclassic/MiniPlayerBar.kt")
        assertTrue(mini.contains("ProgressTick.INTERVAL_MS"))
        assertFalse(mini.contains("postDelayed(this"))
    }
}
