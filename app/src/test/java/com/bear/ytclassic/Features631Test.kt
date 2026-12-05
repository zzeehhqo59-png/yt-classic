package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features631Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun kt(name: String) = File(main, "java/com/bear/ytclassic/$name").readText()

    private fun clip(id: String, ch: String? = null, short: Boolean = true, live: Boolean = false) = VideoItem(
        url = if (short) "https://www.youtube.com/shorts/$id" else "https://www.youtube.com/watch?v=$id",
        title = id, channel = ch.orEmpty(), channelUrl = ch?.let { "https://www.youtube.com/@$it" },
        thumb = "t", avatar = null, durationSec = 15, views = 1, age = "",
        live = live, upcoming = false, members = false, scheduledEpochMs = 0, shortForm = short,
    )

    @Test fun versionIs631() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        val code = Regex("versionCode = (\\d+)").find(g)!!.groupValues[1].toInt()
        assertTrue(code >= 7031)
    }

    // ---- starvation rules ----
    @Test fun loadsUntilFiveAhead() {
        assertEquals(5, ShortsAhead.TARGET_AHEAD)
        assertTrue(ShortsAhead.keepLoading(0, 5, true))      // 4 ahead
        assertFalse(ShortsAhead.keepLoading(0, 6, true))     // 5 ahead
        assertFalse(ShortsAhead.keepLoading(0, 1, false))
        // triggers 4 clips from the end
        assertTrue(ShortsLogic.shouldLoadMore(6, 11, true))
        assertTrue(ShortsLogic.shouldLoadMore(9, 10, true))
        assertFalse(ShortsLogic.shouldLoadMore(9, 10, false))
        assertFalse(ShortsLogic.shouldLoadMore(0, 0, true))
    }

    @Test fun endPageAlwaysThereOnceClipsShown() {
        assertFalse(ShortsAhead.showFooter(0))
        assertTrue(ShortsAhead.showFooter(1))
        assertTrue(ShortsAhead.onFooter(3, 3))
        assertFalse(ShortsAhead.onFooter(2, 3))
        assertFalse(ShortsAhead.onFooter(0, 0))
        assertEquals("กำลังหาคลิปถัดไป", ShortsAhead.FOOTER_TEXT)
    }

    @Test fun antiStreakNeverHoldsTheOnlyClip() {
        val a1 = clip("a1xxxxxxxxx", "a")
        // last shown clip is channel a, only an "a" clip arrives and nothing is ahead: still added
        val r = ShortsAhead.arrange(listOf(a1), emptyList(), before = ShortsSpread.key(a1), after = null, ahead = 0)
        assertEquals(listOf(a1.url), r.add.map { it.url })
        // 6.3.2: only one channel left: shown even with clips ahead (never starve)
        val h = ShortsAhead.arrange(listOf(a1), emptyList(), before = ShortsSpread.key(a1), after = null, ahead = 3)
        assertEquals(listOf(a1.url), h.add.map { it.url })
        // another channel available: the same-channel clip waits behind it
        val a2 = clip("a2xxxxxxxxx", "a")
        val b1 = clip("b1xxxxxxxxx", "b")
        val n = ShortsAhead.arrange(listOf(a2, b1), emptyList(), before = ShortsSpread.key(a1), after = null, ahead = 3)
        assertEquals(listOf(b1.url, a2.url), n.add.map { it.url })
        assertTrue(n.held.isEmpty())
    }

    @Test fun spreadKeepsAtLeastOne() {
        val same = listOf(clip("a1xxxxxxxxx", "a"), clip("a2xxxxxxxxx", "a"))
        assertEquals(1, ShortsAhead.spread(same).size)
        assertTrue(ShortsAhead.spread(emptyList()).isEmpty())
    }

    // ---- old source mix ----
    @Test fun controllerHasEndPageAndBufferedLoading() {
        val c = kt("ShortsController.kt")
        assertTrue(c.contains("ConcatAdapter(adapter, footer)"))
        assertTrue(c.contains("ShortsAhead.onFooter"))
        assertTrue(c.contains("ShortsAhead.keepLoading"))
        assertTrue(c.contains("ShortsAhead.MAX_MISSES"))
        assertFalse(kt("ShortsPagerAdapter.kt").contains("setOnLongClickListener"))
        assertTrue(File(main, "res/layout/item_shorts_footer.xml").exists())
    }
}
