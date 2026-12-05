package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import java.io.File

/** 6.3.6b: behaviour tests for the Shorts feed fixes, tab chrome, seen expiry and failing clips. */
class Features636bTest {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L

    private fun clip(id: String, ch: String, ms: Long = 0, sort: Long = 0) = VideoItem(
        url = "https://www.youtube.com/shorts/$id", title = id, channel = ch, channelUrl = "https://www.youtube.com/channel/$ch",
        thumb = "t", avatar = null, durationSec = 15, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0, shortForm = true, uploadedMs = ms, sortMs = sort,
    )

    // ---- tab chrome / orientation (the 6.3.6a lock was one tab late) ----
    private val home = 1; private val shorts = 2; private val subs = 3; private val library = 4

    @Test fun shortsTabLocksPortraitOnTheSameTap() {
        val t = TabChrome(shorts, library)
        t.select(home)
        assertEquals(TabOrientation.DEFAULT, t.orientation(showShortsTab = true))
        val c = t.select(shorts)
        assertFalse("no top bar on Shorts", c.topBar)
        assertEquals("portrait right away, not on the next tap", TabOrientation.PORTRAIT, t.orientation(true))
        t.select(home)
        assertEquals("leaving Shorts unlocks right away", TabOrientation.DEFAULT, t.orientation(true))
    }

    @Test fun tabSequenceAlwaysMatchesTheSelectedTab() {
        val t = TabChrome(shorts, library)
        for (id in listOf(home, shorts, subs, shorts, library, shorts, shorts, home)) {
            val c = t.select(id)
            assertEquals(id == shorts, t.shortsVisible(true))
            assertEquals(id != shorts, c.topBar)
            assertEquals(id == library, c.gear)
            assertEquals(if (id == shorts) TabOrientation.PORTRAIT else TabOrientation.DEFAULT, t.orientation(true))
        }
    }

    @Test fun restoredShortsTabHidesTopBarAndShortsOffNeverLocks() {
        val t = TabChrome(shorts, library)
        t.select(home)      // onCreate after process death sees the default tab
        val c = t.select(shorts) // onRestoreInstanceState re-applies the restored tab
        assertFalse(c.topBar)
        assertEquals(TabOrientation.DEFAULT, t.orientation(showShortsTab = false))
    }

    // ---- undated estimate / newest first ----
    @Test fun undatedClipsGetAnEstimateJustOlderThanTheFeed() {
        val dates = mapOf("a" to now - day, "b" to now - 2 * day)
        val out = ShortsDiscover.estimate(listOf(clip("a", "P", ms = now - day), clip("x", "P"), clip("y", "P")), dates)
        assertEquals(0L, out[1].uploadedMs) // no date shown
        assertEquals(now - 2 * day - ShortsDiscover.RANK_STEP_MS, out[1].sortMs)
        assertEquals(now - 2 * day - 2 * ShortsDiscover.RANK_STEP_MS, out[2].sortMs)
        assertTrue(ShortsDiscover.estimate(listOf(clip("x", "P")), emptyMap())[0].sortMs == 0L)
        assertEquals(now - 2 * day - 6 * ShortsDiscover.RANK_STEP_MS, ShortsDiscover.estimate(listOf(clip("z", "P")), dates, 5)[0].sortMs)
    }

    @Test fun recentUndatedBeatsOldDated() {
        val oldDated = clip("nasa1", "NASA", ms = now - 30 * day)
        val recentUndated = clip("pptv1", "PPTV", sort = now - 2 * day)
        val noFeed = clip("lin1", "LIN")
        val p = ShortsDiscover.newestFirst(listOf(listOf(oldDated), listOf(recentUndated), listOf(noFeed)), emptySet())
        assertEquals(listOf("pptv1", "nasa1", "lin1"), p.items.map { it.title })
        assertEquals(listOf(1, 1, 1), p.picked.toList())
    }

    @Test fun takeNewerUsesRealDatesOnly() {
        val p = ShortsDiscover.newestFirst(listOf(listOf(clip("e", "A", sort = now))), emptySet(), newerThan = now - day)
        assertTrue(p.items.isEmpty())
    }

    // ---- rotation ----
    @Test fun nextChannelIsFewestTurnsThenNewestUpload() {
        assertEquals(0, ShortsDiscover.pickNext(listOf(null, null, null)))
        assertEquals(2, ShortsDiscover.pickNext(listOf(5L, null, 9L)))
        assertEquals("a channel that had its turn waits", 1, ShortsDiscover.pickNext(listOf(9L, 1L), listOf(1, 0)))
        assertEquals(0, ShortsDiscover.pickNext(listOf(0L, 0L)))
        assertEquals(6, ShortsDiscover.CHANNEL_CAP)
        assertTrue(ShortsDiscover.toOpen(open = 8, queued = 100) == 0)
    }

    @Test fun firstPageWaitsForAMix() {
        assertFalse(ShortsDiscover.firstPageEnough(1, 8, batchDone = false, waitedMs = 1_500))
        assertTrue(ShortsDiscover.firstPageEnough(3, 9, false, 0))
        assertTrue(ShortsDiscover.firstPageEnough(1, 24, false, 0))
        assertTrue(ShortsDiscover.firstPageEnough(1, 3, true, 0))
        assertTrue(ShortsDiscover.firstPageEnough(1, 3, false, ShortsDiscover.FIRST_MAX_WAIT_MS))
        assertFalse(ShortsDiscover.firstPageEnough(0, 0, true, 60_000))
    }

    // ---- feed stats ----
    @Test fun emptyAndUncoveredFeedsAreNamedNotSuccess() {
        val ok = ChannelDates.Outcome(mapOf("v" to 1L), null)
        assertNull(ChannelDates.kind(ok, 1))
        assertEquals(ChannelDates.KIND_UNCOVERED, ChannelDates.kind(ok, 0))
        assertEquals(ChannelDates.KIND_EMPTY, ChannelDates.kind(ChannelDates.Outcome(emptyMap(), null), 0))
        assertEquals("timeout", ChannelDates.kind(ChannelDates.Outcome(emptyMap(), "timeout"), 0))
        assertEquals(
            "Shorts ฟีดวันลง: สำเร็จ 2 ช่อง · ฟีดว่าง 1 ช่อง · ฟีดไม่ครอบคลุม 5 ช่อง · ล้มเหลว 1 ช่อง (timeout)",
            ChannelDates.formatStats(2, mapOf(ChannelDates.KIND_UNCOVERED to 5, "timeout" to 1, ChannelDates.KIND_EMPTY to 1)),
        )
    }

    // ---- seen expiry ----
    @Test fun seenIdsExpireButBadClipsStay() {
        val t = 20_000L
        val raw = ShortsSeen.encode(linkedMapOf("old" to t - 30, "new" to t - 1, "bad" to ShortsSeen.FOREVER))
        val m = ShortsSeen.decode(raw, t)
        assertEquals(listOf("new", "bad"), m.keys.toList())
        assertEquals(t, ShortsSeen.decode("[\"legacyid1234\"]", t)["legacyid1234"]) // pre-6.3.6b ids start today
        assertFalse(ShortsSeen.expired(ShortsSeen.FOREVER, Long.MAX_VALUE / 2))
        assertTrue(ShortsSeen.decode("not json", t).isEmpty())
    }

    // ---- saved batch / failing clips ----
    @Test fun staleSavedClipsAreNotUsedToStart() {
        assertTrue(ShortsSaved.fresh(clip("u", "A"), now))
        assertTrue(ShortsSaved.fresh(clip("d", "A", ms = now - 13 * day), now))
        assertFalse(ShortsSaved.fresh(clip("o", "A", ms = now - 400 * day), now))
        val back = ShortsSaved.decode(ShortsSaved.encode(listOf(clip("abcdefghijk", "A", sort = 42))))
        assertEquals(42L, back[0].sortMs)
    }

    @Test fun failingClipsAreDropped() {
        assertTrue(ShortsErrors.shouldDrop(1, unavailable = true))
        assertFalse(ShortsErrors.shouldDrop(1, unavailable = false))
        assertTrue(ShortsErrors.shouldDrop(ShortsErrors.MAX_ERRORS, false))
        assertTrue(ShortsErrors.isUnavailable(RuntimeException(ContentNotAvailableException("This video is not available"))))
        assertFalse(ShortsErrors.isUnavailable(java.net.SocketTimeoutException()))
    }

    @Test fun commentsCacheIsCapped() {
        val m = ShortsLogic.lru<String, Int>(ShortsLogic.COMMENTS_KEEP)
        for (i in 1..10) m["c$i"] = i
        assertEquals(ShortsLogic.COMMENTS_KEEP, m.size)
        m["c7"]; m["c11"] = 11
        assertTrue("recently used stays", "c7" in m)
        assertFalse("c8" in m)
    }

    @Test fun versionIs636b() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        assertTrue(g.contains("versionName = \"6.3.6b\""))
        assertTrue(g.contains("versionCode = 7038"))
    }
}
