package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features632Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun kt(name: String) = File(main, "java/com/bear/ytclassic/$name").readText()
    private fun res(name: String) = File(main, "res/layout/$name").readText()

    private fun clip(id: String, ch: String, ms: Long = 0, short: Boolean = true, thumb: String? = "t") = VideoItem(
        url = if (short) "https://www.youtube.com/shorts/$id" else "https://www.youtube.com/watch?v=$id",
        title = id, channel = ch, channelUrl = "https://www.youtube.com/@$ch",
        thumb = thumb, avatar = null, durationSec = 15, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0, shortForm = short, uploadedMs = ms,
    )

    @Test fun versionIs632() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        val code = Regex("versionCode = (\\d+)").find(g)!!.groupValues[1].toInt()
        assertTrue(code >= 7032)
    }

    // ---- A: subscriptions only, round-robin ----
    @Test fun roundRobinTakesOnePerChannelNewestFirst() {
        val a = listOf(clip("a1xxxxxxxxx", "a", 10), clip("a2xxxxxxxxx", "a", 5))
        val b = listOf(clip("b1xxxxxxxxx", "b", 30), clip("b2xxxxxxxxx", "b", 1))
        val c = listOf(clip("c1xxxxxxxxx", "c", 20))
        val p = ShortsDiscover.newestFirst(listOf(a, b, c), emptySet())
        assertEquals(listOf("b1xxxxxxxxx", "c1xxxxxxxxx", "a1xxxxxxxxx", "b2xxxxxxxxx", "a2xxxxxxxxx"), p.items.map { it.title })
        assertEquals(3, p.channels)
        assertEquals("Shorts หน้า 2: ช่องที่ติดตาม 5 คลิป จาก 3 ช่อง", p.summary(2))
        assertEquals(listOf(2, 2, 1), p.consumed.toList())
    }

    @Test fun roundRobinSkipsSeenHiddenNonShortsAndCountsThemConsumed() {
        val a = listOf(clip("a1xxxxxxxxx", "a"), clip("a2xxxxxxxxx", "a"), clip("a3xxxxxxxxx", "a", short = false))
        val b = listOf(clip("b1xxxxxxxxx", "b"))
        val p = ShortsDiscover.newestFirst(listOf(a, b), seen = setOf("a1xxxxxxxxx"), hiddenVideos = setOf(b[0].url))
        assertEquals(listOf("a2xxxxxxxxx"), p.items.map { it.title })
        assertEquals(listOf(3, 1), p.consumed.toList())
    }

    @Test fun roundRobinRespectsPageSizeAndLeavesRest() {
        val buckets = (1..10).map { n -> listOf(clip("c${n}xxxxxxxxxx".take(11), "c$n"), clip("d${n}xxxxxxxxxx".take(11), "c$n")) }
        val p = ShortsDiscover.newestFirst(buckets, emptySet())
        assertEquals(ShortsDiscover.PAGE, p.items.size)
        assertEquals(8, p.channels)
        assertEquals(ShortsDiscover.PAGE, p.consumed.sum())
    }

    @Test fun onlyOneChannelLeftStillShows() {
        val a = (1..3).map { clip("a${it}xxxxxxxxx".take(11), "a") }
        assertEquals(3, ShortsDiscover.newestFirst(listOf(a), emptySet()).items.size)
    }

    @Test fun endModes() {
        assertEquals(ShortsAhead.End.NO_SUBS, ShortsAhead.endMode(hasSubs = false, exhausted = true))
        assertEquals(ShortsAhead.End.DONE, ShortsAhead.endMode(hasSubs = true, exhausted = true))
        assertEquals(ShortsAhead.End.LOADING, ShortsAhead.endMode(hasSubs = true, exhausted = false))
        assertEquals(ShortsAhead.End.LOADING, ShortsAhead.endMode(hasSubs = null, exhausted = false))
        assertEquals("ดูคลิปจากช่องที่ติดตามครบแล้ว", ShortsAhead.DONE_TEXT)
        assertEquals("โหลดใหม่", ShortsAhead.RELOAD_TEXT)
        assertTrue(ShortsAhead.NO_SUBS_TEXT.contains("ติดตามช่องก่อน"))
    }

    @Test fun feedUsesOnlySubscriptionShortsTabs() {
        val feed = kt("ShortsFeed.kt")
        assertTrue(feed.contains("Subs.all()"))
        assertTrue(feed.contains("ShortsTabPager(Repo.channelTab(ch.url, ChannelTabs.SHORTS)"))
        assertTrue(feed.contains("ShortsDiscover.newestFirst"))
        assertFalse(feed.contains("searchPager"))
        assertFalse(feed.contains("kioskList"))
        assertFalse(feed.contains("relatedItems"))
        assertFalse(feed.contains("watchedChannelUrls"))
        assertTrue(feed.contains("ProblemLog.info"))
    }

    @Test fun endPageAndEmptyScreenHaveReload() {
        assertTrue(res("item_shorts_footer.xml").contains("shortsFooterReload"))
        assertTrue(res("shorts_feed.xml").contains("emptyReload"))
        val c = kt("ShortsController.kt")
        assertTrue(c.contains("fun reloadFromEnd"))
        assertTrue(c.contains("fun showNoClips"))
        assertFalse(kt("ShortsFooterAdapter.kt").contains("setOnLongClickListener"))
    }

    // ---- B: no stale frame on a failed clip ----
    @Test fun posterIsAboveThePlayer() {
        val page = res("item_shorts_page.xml")
        assertTrue(page.indexOf("@+id/shortsPoster") > page.indexOf("@+id/shortsPlayer"))
    }

    @Test fun videoShowsOnlyForItsOwnClipAfterFirstFrame() {
        assertTrue(ShortsLogic.showVideo(true, true, null, "u1", "u1"))
        assertFalse(ShortsLogic.showVideo(true, true, null, "u0", "u1")) // previous clip's frame
        assertFalse(ShortsLogic.showVideo(true, true, "เล่นไม่ได้", "u1", "u1"))
        assertFalse(ShortsLogic.showVideo(true, false, null, "u1", "u1"))
        assertFalse(ShortsLogic.showVideo(false, true, null, "u1", "u1"))
    }

    @Test fun posterFallsBackToVideoIdThumbnail() {
        assertEquals("t", ShortsAhead.posterUrl(clip("abcdefghijk", "a")))
        assertEquals("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg", ShortsAhead.posterUrl(clip("abcdefghijk", "a", thumb = null)))
        assertNull(ShortsAhead.posterUrl(clip("x", "a", thumb = "").copy(url = "")))
    }

    @Test fun failureLogHasIdAndReasonAndSkipsAfterRetry() {
        assertEquals("คลิป abcdefghijk · เล่นคลิปนี้ไม่ได้", ShortsLogic.failDetail("https://www.youtube.com/shorts/abcdefghijk", "เล่นคลิปนี้ไม่ได้"))
        assertTrue(ShortsLogic.failDetail(null, null).contains("ไม่ทราบสาเหตุ"))
        assertTrue(kt("ShortsPlayback.kt").contains("ShortsLogic.failDetail"))
        assertTrue(kt("ShortsController.kt").contains("ShortsPlayback.retryCurrent { skipToNext() }"))
    }
}
