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
        assertTrue(g.contains("versionName = \"6.3.1\""))
        assertTrue(g.contains("versionCode = 7031"))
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
        // clips still ahead: hold it for later (not lost)
        val h = ShortsAhead.arrange(listOf(a1), emptyList(), before = ShortsSpread.key(a1), after = null, ahead = 3)
        assertTrue(h.add.isEmpty())
        assertEquals(listOf(a1.url), h.held.map { it.url })
        // held clip comes back with the next batch, after another channel
        val b1 = clip("b1xxxxxxxxx", "b")
        val n = ShortsAhead.arrange(listOf(b1), h.held, before = ShortsSpread.key(a1), after = null, ahead = 3)
        assertEquals(listOf(b1.url, a1.url), n.add.map { it.url })
        assertTrue(n.held.isEmpty())
    }

    @Test fun spreadKeepsAtLeastOne() {
        val same = listOf(clip("a1xxxxxxxxx", "a"), clip("a2xxxxxxxxx", "a"))
        assertEquals(1, ShortsAhead.spread(same).size)
        assertTrue(ShortsAhead.spread(emptyList()).isEmpty())
    }

    // ---- old source mix ----
    @Test fun firstPageShowsWithOneClip() {
        val p = ShortsDiscover.composePage(listOf(clip("s1xxxxxxxxx", "s")), emptyList(), emptySet())
        assertEquals(1, p.items.size)
        assertEquals(1, p.search)
    }

    @Test fun pageMixesSearchAndKioskAndSkipsSeenHiddenLiveAndNonShorts() {
        val s = (1..6).map { clip("s${it}xxxxxxxxx".take(11), "s$it") }
        val k = listOf(clip("k1xxxxxxxxx", "k1"), clip("k2xxxxxxxxx", "k2", live = true), clip("k3xxxxxxxxx", "k3", short = false))
        val p = ShortsDiscover.composePage(s, k, seen = setOf(ShortsLogic.clipId(s[0].url)), hiddenVideos = setOf(s[1].url))
        val urls = p.items.map { it.url }
        assertFalse(s[0].url in urls); assertFalse(s[1].url in urls)
        assertFalse(k[1].url in urls); assertFalse(k[2].url in urls)
        assertTrue(k[0].url in urls)
        assertEquals(1, p.kiosk); assertEquals(4, p.search)
        assertTrue(p.summary(1).contains("ค้นหา 4"))
        assertTrue(p.items.size <= ShortsDiscover.PAGE)
    }

    @Test fun neverSameChannelTwiceInARow() {
        val s = listOf(clip("a1xxxxxxxxx", "a"), clip("a2xxxxxxxxx", "a"), clip("b1xxxxxxxxx", "b"), clip("a3xxxxxxxxx", "a"))
        val items = ShortsDiscover.composePage(s, emptyList(), emptySet()).items
        for (i in 1 until items.size) assertTrue(ShortsSpread.key(items[i]) != ShortsSpread.key(items[i - 1]))
    }

    @Test fun sourcesAreGeneralSearchesAndNonLiveKiosks() {
        assertEquals(listOf("#shorts", "shorts"), ShortsDiscover.QUERIES)
        assertEquals("all", ShortsDiscover.SEARCH_FILTER)
        assertEquals(listOf("trending_music", "trending_gaming"), ShortsDiscover.kioskIds(listOf("live", "trending_music", "trending_gaming")))
        val feed = kt("ShortsFeed.kt")
        assertFalse(feed.contains("RelatedShortsPager"))
        assertFalse(feed.contains("ChannelTabs.SHORTS"))
        assertTrue(feed.contains("ProblemLog.info"))
    }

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
