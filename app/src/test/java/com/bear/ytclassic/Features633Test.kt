package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId

class Features633Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun kt(name: String) = File(main, "java/com/bear/ytclassic/$name").readText()
    private fun lay(name: String) = File(main, "res/layout/$name").readText()

    private fun clip(id: String, ch: String, ms: Long = 0) = VideoItem(
        url = "https://www.youtube.com/shorts/$id", title = id, channel = ch, channelUrl = "https://www.youtube.com/@$ch",
        thumb = "t", avatar = null, durationSec = 15, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0, shortForm = true, uploadedMs = ms,
    )
    private fun ids(p: ShortsDiscover.Pick) = p.items.map { it.title }

    // ---- Shorts: newest first across channels + anti-streak ----
    @Test fun mergesNewestFirstAcrossChannels() {
        val a = listOf(clip("a1xxxxxxxxx", "a", 100), clip("a2xxxxxxxxx", "a", 90), clip("a3xxxxxxxxx", "a", 80))
        val b = listOf(clip("b1xxxxxxxxx", "b", 95))
        val c = listOf(clip("c1xxxxxxxxx", "c", 200))
        assertEquals(listOf("c1xxxxxxxxx", "a1xxxxxxxxx", "b1xxxxxxxxx", "a2xxxxxxxxx", "a3xxxxxxxxx"), ids(ShortsDiscover.newestFirst(listOf(a, b, c), emptySet())))
    }

    @Test fun antiStreakSwapsInNewestOtherChannel() {
        val a = listOf(clip("a1xxxxxxxxx", "a", 100), clip("a2xxxxxxxxx", "a", 99), clip("a3xxxxxxxxx", "a", 98))
        val b = listOf(clip("b1xxxxxxxxx", "b", 50), clip("b2xxxxxxxxx", "b", 40))
        val c = listOf(clip("c1xxxxxxxxx", "c", 60))
        // a1, then a2 is a streak -> newest other head c1, then a2 again is fine only after another channel
        assertEquals(
            listOf("a1xxxxxxxxx", "c1xxxxxxxxx", "a2xxxxxxxxx", "b1xxxxxxxxx", "a3xxxxxxxxx", "b2xxxxxxxxx"),
            ids(ShortsDiscover.newestFirst(listOf(a, b, c), emptySet())),
        )
    }

    @Test fun antiStreakAcrossPagesUsesBefore() {
        val a = listOf(clip("a1xxxxxxxxx", "a", 100))
        val b = listOf(clip("b1xxxxxxxxx", "b", 10))
        val before = ShortsSpread.key(a[0])
        assertEquals(listOf("b1xxxxxxxxx", "a1xxxxxxxxx"), ids(ShortsDiscover.newestFirst(listOf(a, b), emptySet(), before = before)))
    }

    @Test fun singleChannelStillShownInOrder() {
        val a = listOf(clip("a1xxxxxxxxx", "a", 100), clip("a2xxxxxxxxx", "a", 90), clip("a3xxxxxxxxx", "a", 80))
        assertEquals(listOf("a1xxxxxxxxx", "a2xxxxxxxxx", "a3xxxxxxxxx"), ids(ShortsDiscover.newestFirst(listOf(a), emptySet())))
    }

    @Test fun undatedClipsGoAfterDatedKeepingTabOrder() {
        val a = listOf(clip("a1xxxxxxxxx", "a"), clip("a2xxxxxxxxx", "a"))
        val b = listOf(clip("b1xxxxxxxxx", "b", 5), clip("b2xxxxxxxxx", "b"))
        val c = listOf(clip("c1xxxxxxxxx", "c"))
        val p = ShortsDiscover.newestFirst(listOf(a, b, c), emptySet())
        assertEquals("b1xxxxxxxxx", p.items[0].title)
        // all undated after the dated one; every channel's tab order is preserved
        assertEquals(listOf("a1xxxxxxxxx", "a2xxxxxxxxx"), ids(p).filter { it.startsWith("a") })
        assertEquals(5, p.items.size)
        assertTrue(p.items.drop(1).all { it.uploadedMs == 0L })
    }

    @Test fun newerThanOnlyTakesFresherClipsAndLeavesTheRest() {
        val a = listOf(clip("a1xxxxxxxxx", "a", 100), clip("a2xxxxxxxxx", "a", 10))
        val b = listOf(clip("b1xxxxxxxxx", "b"), clip("b2xxxxxxxxx", "b", 70))
        val p = ShortsDiscover.newestFirst(listOf(a, b), emptySet(), newerThan = 50)
        assertEquals(listOf("a1xxxxxxxxx"), ids(p))
        assertEquals(listOf(1, 0), p.consumed.toList()) // a2 and undated b1 stay buffered
    }

    @Test fun seenAndHiddenStillSkipped() {
        val a = listOf(clip("a1xxxxxxxxx", "a", 100), clip("a2xxxxxxxxx", "a", 90))
        val b = listOf(clip("b1xxxxxxxxx", "b", 95))
        val p = ShortsDiscover.newestFirst(listOf(a, b), seen = setOf("a1xxxxxxxxx"), hiddenVideos = setOf(b[0].url))
        assertEquals(listOf("a2xxxxxxxxx"), ids(p))
    }

    // ---- Home: newest first, taste only within the same calendar day ----
    private data class H(val id: String, val ms: Long, val score: Double)

    @Test fun sameDayTiebreakUsesScoreOnly() {
        val utc = ZoneId.of("UTC")
        val day = 20_000L * 86_400_000L
        val h = 3_600_000L
        val items = listOf(
            H("early-low", day + 1 * h, 1.0), H("late-high", day + 5 * h, 5.0), H("prev-day-top", day - 2 * h, 99.0),
            H("next-day", day + 30 * h, 0.1), H("undated-high", 0, 50.0), H("undated-low", 0, 1.0),
        )
        val out = RecScoring.newestFirst(items, { it.ms }, { it.score }, utc).map { it.id }
        assertEquals(listOf("next-day", "late-high", "early-low", "prev-day-top", "undated-high", "undated-low"), out)
    }

    @Test fun dayBoundaryFollowsDeviceZone() {
        val ms = 20_000L * 86_400_000L + 23 * 3_600_000L // 23:00 UTC
        assertEquals(RecScoring.dayOf(ms, ZoneId.of("UTC")) + 1, RecScoring.dayOf(ms, ZoneId.of("Asia/Bangkok")))
    }

    @Test fun capKeepsThreePerChannelInFirst24ThenOverflowFollows() {
        val list = (1..10).map { "A" to it } + (1..30).map { "c$it" to 1 }
        val out = RecScoring.capPerChannel(list, { it.first }, 3, 24)
        assertEquals(3, out.take(24).count { it.first == "A" })
        assertEquals(40, out.size)
        assertEquals(24, out.take(24).size)
    }

    // ---- "ใหม่" badge rule ----
    @Test fun badgeRule() {
        assertTrue(NewBadge.isNew(2_000, 1_000))
        assertFalse(NewBadge.isNew(1_000, 1_000))
        assertFalse(NewBadge.isNew(500, 1_000))
        assertFalse(NewBadge.isNew(0, 1_000))
        assertFalse("first run has no previous open", NewBadge.isNew(2_000, 0))
        val v = clip("a1xxxxxxxxx", "a", 2_000)
        assertFalse(NewBadge.isNew(v.copy(kind = 1))) // channels/playlists never get it
    }

    @Test fun previousOpenIsReadBeforeItIsOverwritten() {
        val o = NewBadge.start(storedLastOpen = 1_000, now = 5_000)
        assertEquals(1_000, o.previous)
        assertEquals(5_000, o.lastOpen)
        // short trips to the background keep the same open; a long gap starts a new one
        assertEquals(o, NewBadge.foreground(o, 6_000, 6_000 + 60_000))
        val n = NewBadge.foreground(o, 6_000, 6_000 + NewBadge.SESSION_GAP_MS + 1)
        assertEquals(5_000, n.previous)
        assertEquals(6_000 + NewBadge.SESSION_GAP_MS + 1, n.lastOpen)
    }

    @Test fun datesAreResolvedForRecentClipsOnly() {
        val now = 10L * 86_400_000L
        assertTrue(ShortsDates.shouldDateNext(0, 0, now)) // head always
        assertTrue(ShortsDates.shouldDateNext(1, now - 1_000, now))
        assertFalse(ShortsDates.shouldDateNext(1, now - 30L * 86_400_000L, now))
        assertFalse(ShortsDates.shouldDateNext(ShortsDates.MAX_PER_CHANNEL, now, now))
    }

    // ---- wiring ----
    @Test fun wiring() {
        for (l in listOf("item_video_big.xml", "item_video_compact.xml")) assertTrue(lay(l).contains("@+id/newBadge"))
        assertTrue(lay("item_shorts_page.xml").contains("@+id/shortsNew"))
        assertTrue(kt("VideoAdapter.kt").contains("NewBadge.isNew(it)"))
        assertTrue(kt("MainActivity.kt").contains("showNew = true"))
        assertTrue(kt("Tabs.kt").contains("showNew = true"))
        assertTrue(kt("ShortsPagerAdapter.kt").contains("NewBadge.isNew(item)"))
        assertTrue(kt("App.kt").indexOf("NewBadge.onAppStart()") > kt("App.kt").indexOf("Prefs.init"))
        assertTrue(kt("Recommender.kt").contains("RecScoring.newestFirst"))
        assertTrue(kt("Recommender.kt").contains("else if (force)"))
        assertTrue(kt("ShortsFeed.kt").contains("ShortsDiscover.newestFirst"))
        assertTrue(kt("ShortsController.kt").contains("ShortsFeed.takeNewer"))
        assertTrue(kt("ShortsSaved.kt").contains("uploadedMs"))
    }

    @Test fun versionIs633() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        assertTrue(g.contains("versionName = \"6.3.3\""))
        assertTrue(g.contains("versionCode = 7033"))
    }
}
