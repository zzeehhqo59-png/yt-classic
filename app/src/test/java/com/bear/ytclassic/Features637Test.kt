package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 6.3.7 การติดตาม: live pin, section order, เกี่ยวข้องที่สุด selection, reselect scroll. */
class Features637Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L

    private fun v(id: String, ch: String = "A", ageDays: Double = 1.0, live: Boolean = false, views: Long = 100,
                  upcoming: Boolean = false, short: Boolean = false, kind: Int = 0) = VideoItem(
        url = "https://www.youtube.com/watch?v=$id", title = id, channel = ch, channelUrl = "https://www.youtube.com/channel/$ch",
        thumb = "t", avatar = null, durationSec = if (short) 30 else 600, views = views, age = "",
        live = live, upcoming = upcoming, members = false, scheduledEpochMs = 0,
        uploadedMs = if (live) 0 else now - (ageDays * day).toLong(), shortForm = short, kind = kind,
    )
    private fun c(v: VideoItem, score: Double) = SubsRelevant.Cand(v, v.channel, score)
    private fun ids(l: List<VideoItem>) = l.map { it.title }

    // ---- live pin ----
    @Test fun liveNowAlwaysFirstMoreViewersFirst() {
        val out = SubsFeedOrder.sort(listOf(v("new", ageDays = 0.01), v("l1", live = true, views = 81), v("old", ageDays = 9.0), v("l2", live = true, views = 5_000)))
        assertEquals(listOf("l2", "l1", "new", "old"), ids(out))
        val unknown = SubsFeedOrder.sort(listOf(v("lx", live = true, views = -1), v("ly", live = true, views = 3)))
        assertEquals(listOf("ly", "lx"), ids(unknown))
    }

    @Test fun viewersOnlyWhenTheDataHasThem() {
        assertEquals("ดูอยู่ 81 คน", SubsFeedOrder.viewersLabel(v("l", live = true, views = 81)))
        assertNull(SubsFeedOrder.viewersLabel(v("l", live = true, views = -1)))
        assertNull(SubsFeedOrder.viewersLabel(v("l", live = true, views = 0)))
        assertNull(SubsFeedOrder.viewersLabel(v("n", views = 81)))
    }

    // ---- placement ----
    @Test fun rowUnderLivesOrOnTop() {
        val S = SubsFeedOrder.Section.values()
        assertEquals(listOf(S[0], S[1], S[2]), SubsFeedOrder.sections(liveCount = 2, rowShown = true, latestCount = 5))
        assertEquals("no live: row first", listOf(S[1], S[2]), SubsFeedOrder.sections(0, true, 5))
        assertEquals(listOf(S[0], S[2]), SubsFeedOrder.sections(1, false, 5))
        assertTrue(SubsFeedOrder.rowShown(enabled = true, rowItems = 3))
        assertFalse("settings switch off", SubsFeedOrder.rowShown(enabled = false, rowItems = 3))
        assertFalse(SubsFeedOrder.rowShown(true, 0))
        // the fragment's ConcatAdapter follows the same order
        val tabs = File(main, "java/com/bear/ytclassic/Tabs.kt").readText()
        assertTrue(tabs.contains("ConcatAdapter(header, lives, row.adapter, latestTitle, videos)"))
    }

    // ---- selection ----
    @Test fun bestScoreFirstNoSameChannelBackToBack() {
        val cands = listOf(c(v("a1", "A"), 9.0), c(v("a2", "A"), 8.0), c(v("b1", "B"), 7.0), c(v("a3", "A"), 6.0), c(v("c1", "C"), 1.0))
        val out = SubsRelevant.pick(cands, now, { false })
        assertEquals(listOf("a1", "b1", "a2", "c1", "a3"), ids(out))
        for (i in 1 until out.size) assertFalse(out[i].channel == out[i - 1].channel)
    }

    @Test fun stopsRatherThanRepeatAChannelAndCapsAtTen() {
        assertEquals(listOf("a1"), ids(SubsRelevant.pick(listOf(c(v("a1", "A"), 2.0), c(v("a2", "A"), 1.0)), now, { false })))
        val many = (1..30).map { c(v("x$it", if (it % 2 == 0) "E" else "O"), 100.0 - it) }
        assertEquals(SubsRelevant.MAX_ITEMS, SubsRelevant.pick(many, now, { false }).size)
    }

    @Test fun fourteenDaysThenThirtyWhenFewerThanFour() {
        val recent = (1..4).map { c(v("r$it", "C$it", ageDays = 3.0), 1.0) }
        val older = c(v("o", "Z", ageDays = 20.0), 50.0)
        assertFalse("enough in 14 days: older left out", "o" in ids(SubsRelevant.pick(recent + older, now, { false })))
        val few = recent.take(3) + older + c(v("ancient", "Y", ageDays = 40.0), 99.0)
        val out = ids(SubsRelevant.pick(few, now, { false }))
        assertEquals("o", out.first())
        assertFalse("never past 30 days", "ancient" in out)
    }

    @Test fun hiddenSeenShortsLiveUpcomingFiltered() {
        val cands = listOf(
            c(v("ok", "A"), 1.0), c(v("seen", "B"), 9.0), c(v("hid", "C"), 9.0), c(v("hidch", "D"), 9.0),
            c(v("sh", "E", short = true), 9.0), c(v("lv", "F", live = true), 9.0), c(v("up", "G", upcoming = true), 9.0),
            c(v("pl", "H", kind = 2), 9.0),
        )
        val out = SubsRelevant.pick(cands, now, { it.endsWith("seen") }, hiddenUrls = setOf("https://www.youtube.com/watch?v=hid"), hiddenChannels = setOf("D"))
        assertEquals(listOf("ok"), ids(out))
    }

    @Test fun partlyWatchedStaysFinishedIsSeen() {
        val w = setOf("u1", "u2", "u3")
        assertFalse(SubsRelevant.seen("u1", w, mapOf("u1" to 400)))
        assertTrue(SubsRelevant.seen("u2", w, mapOf("u2" to 950)))
        assertTrue("opened, no position", SubsRelevant.seen("u3", w, emptyMap()))
        assertFalse(SubsRelevant.seen("new", w, emptyMap()))
        assertEquals(6_000, SubsRelevant.UNDO_MS)
    }

    // ---- reselect ----
    @Test fun reselectJumpsNearTopThenSmooth() {
        assertNull(ScrollTop.jumpRow(0))
        assertNull(ScrollTop.jumpRow(ScrollTop.NEAR_ROW))
        assertEquals(ScrollTop.NEAR_ROW, ScrollTop.jumpRow(200))
        assertNull(ScrollTop.jumpPx(500, 1000))
        assertEquals(1000, ScrollTop.jumpPx(9000, 1000))
        assertNull(ScrollTop.jumpPx(9000, 0))
        val act = File(main, "java/com/bear/ytclassic/MainActivity.kt").readText()
        val r = act.substringAfter("private fun reselect(").substringBefore("/** Done-notification")
        assertTrue(r.contains("nav_subs") && r.contains("nav_library") && r.contains("nav_home"))
        assertFalse("Shorts keeps its clip", r.contains("nav_shorts"))
    }

    @Test fun versionIs637() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        val code = Regex("versionCode = (\\d+)").find(g)!!.groupValues[1].toInt()
        assertTrue(code >= 7039)
    }
}
