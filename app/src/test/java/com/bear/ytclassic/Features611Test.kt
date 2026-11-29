package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features611Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()

    @Test fun accumulationAndSideReset() {
        val zero = SeekLogic.State()
        val back = SeekLogic.tap(zero, -1)
        assertEquals(-1, back.side)
        assertEquals(10, back.accum)
        assertTrue(SeekLogic.isFirst(back))
        assertEquals("-10", SeekLogic.label(back.side, back.accum))

        val back2 = SeekLogic.tap(back, -1)
        assertEquals(20, back2.accum)
        assertFalse(SeekLogic.isFirst(back2))
        assertEquals("-20", SeekLogic.label(back2.side, back2.accum))

        val fwd = SeekLogic.tap(back2, 1)
        assertEquals(1, fwd.side)
        assertEquals(10, fwd.accum)
        assertTrue(SeekLogic.isFirst(fwd))
        assertEquals("+10", SeekLogic.label(fwd.side, fwd.accum))

        val fwd3 = SeekLogic.tap(SeekLogic.tap(fwd, 1), 1)
        assertEquals(30, fwd3.accum)
        assertEquals("+30", SeekLogic.label(fwd3.side, fwd3.accum))
    }

    @Test fun timingsAndHitZones() {
        assertEquals(10, SeekLogic.STEP)
        assertEquals(550L, SeekLogic.HOLD_MS)
        assertEquals(150L, SeekLogic.FADE_OUT_MS)
        assertTrue(SeekLogic.FADE_IN_MS in 50L..100L)
        assertTrue(SeekLogic.CHEVRON_MS in 200L..300L)
        assertEquals(800L, SeekLogic.FOLLOW_MS)
        assertTrue(SeekLogic.EDGE_INSET in 0.20f..0.25f)
        assertEquals(-1, SeekLogic.sideOf(0f, 100f))
        assertEquals(1, SeekLogic.sideOf(50f, 100f))
        assertEquals(1, SeekLogic.sideOf(99f, 100f))
        assertTrue(SeekLogic.isFollowUp(800, 1, 1, 1))
        assertFalse(SeekLogic.isFollowUp(801, 1, 1, 1))
        assertFalse(SeekLogic.isFollowUp(100, 1, -1, 1))
    }

    @Test fun overlayReplacesOldHalfScreenViews() {
        val xml = src("res/layout/activity_watch.xml")
        assertTrue(xml.contains("com.bear.ytclassic.SeekOverlay"))
        assertTrue(xml.contains("@+id/seekOverlay"))
        assertFalse(xml.contains("seekLeft"))
        assertFalse(xml.contains("seekRight"))
        assertFalse(xml.contains("bg_seek_left"))
        assertFalse(xml.contains("bg_seek_right"))
        assertFalse(xml.contains("วินาที"))
        val ctl = src("java/com/bear/ytclassic/WatchControls.kt")
        assertTrue(ctl.contains("SeekOverlay"))
        assertTrue(ctl.contains("SeekLogic"))
        assertTrue(ctl.contains("show(false)"))
        assertTrue(ctl.contains("setIsLongpressEnabled(false)"))
        assertFalse(ctl.contains("seekLeft"))
        assertFalse(ctl.contains("วินาที"))
        val chev = src("res/drawable/ic_seek_chevron.xml")
        assertTrue(chev.contains("strokeLineCap") && chev.contains("round"))
        assertFalse(File(main, "res/drawable/bg_seek_left.xml").exists())
        assertFalse(File(main, "res/drawable/bg_seek_right.xml").exists())
    }
}
