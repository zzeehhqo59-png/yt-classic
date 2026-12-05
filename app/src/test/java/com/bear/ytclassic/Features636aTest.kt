package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features636aTest {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun kt(name: String) = File(main, "java/com/bear/ytclassic/$name").readText()

    private fun clip(id: String, ch: String, ms: Long = 0, url: String = "https://www.youtube.com/shorts/$id") = VideoItem(
        url = url, title = id, channel = ch, channelUrl = "https://www.youtube.com/@$ch",
        thumb = "t", avatar = null, durationSec = 15, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0, shortForm = true, uploadedMs = ms,
    )

    // ---- wait / timeout ----
    @Test fun firstPageShowsImmediatelyWhenDatesResolved() {
        assertTrue(ShortsDiscover.firstPageReady(hasClips = true, datesResolved = true, waitedMs = 0))
        assertFalse("no clips yet", ShortsDiscover.firstPageReady(false, true, 0))
        assertFalse("no clips even after waiting", ShortsDiscover.firstPageReady(false, false, 10_000))
    }

    @Test fun firstPageNeverWaitsLongerThanDateWait() {
        assertFalse(ShortsDiscover.firstPageReady(true, false, ShortsDiscover.DATE_WAIT_MS - 1))
        assertTrue(ShortsDiscover.firstPageReady(true, false, ShortsDiscover.DATE_WAIT_MS))
        assertTrue(ShortsDiscover.firstPageReady(true, false, 60_000))
        assertEquals(1_500L, ShortsDiscover.DATE_WAIT_MS)
        assertTrue(ShortsDiscover.DATE_WAIT_MS <= 1_500L)
    }

    // ---- id matching: RSS videoId vs Shorts-tab URL forms ----
    @Test fun clipIdMatchesRssVideoIdForCommonUrlForms() {
        val id = "Lbnb_HZP9io"
        val urls = listOf(
            "https://www.youtube.com/shorts/$id",
            "https://youtube.com/shorts/$id",
            "https://www.youtube.com/shorts/$id?feature=share",
            "https://www.youtube.com/watch?v=$id",
            "https://www.youtube.com/watch?v=$id&feature=share",
            "https://m.youtube.com/watch?v=$id",
            "https://youtu.be/$id",
            "https://www.youtube.com/embed/$id",
        )
        for (u in urls) assertEquals(u, id, ShortsLogic.clipId(u))
        val dates = mapOf(id to 99L)
        val items = urls.map { clip(id, "nasa", url = it) }
        val out = ChannelDates.apply(items, dates)
        assertTrue(out.all { it.uploadedMs == 99L })
        // already dated items are left alone
        assertEquals(7L, ChannelDates.apply(listOf(clip(id, "nasa", 7)), dates)[0].uploadedMs)
        // unknown id stays 0
        assertEquals(0L, ChannelDates.apply(listOf(clip("abcdefghij1", "nasa")), dates)[0].uploadedMs)
    }

    // ---- re-sort of unshown buffer ----
    @Test fun reorderUnshownNewestFirstKeepsAntiStreakAndDoesNotDrop() {
        val shown = clip("s1xxxxxxxxx", "s", 500)
        val tail = listOf(
            clip("a2xxxxxxxxx", "a", 10),
            clip("b1xxxxxxxxx", "b", 400),
            clip("a1xxxxxxxxx", "a", 300),
        )
        val dates = mapOf("a2xxxxxxxxx" to 450L) // a2 was undated? already has 10; apply won't overwrite
        val dated = ChannelDates.apply(
            listOf(clip("a2xxxxxxxxx", "a"), clip("b1xxxxxxxxx", "b", 400), clip("a1xxxxxxxxx", "a", 300)),
            mapOf("a2xxxxxxxxx" to 450L),
        )
        assertEquals(450L, dated[0].uploadedMs)
        val out = ShortsDiscover.reorder(dated, before = ShortsSpread.key(shown))
        assertEquals(3, out.size)
        assertEquals(setOf("a2xxxxxxxxx", "b1xxxxxxxxx", "a1xxxxxxxxx"), out.map { it.title }.toSet())
        // newest first: a2 (450), then not another a → b1 (400), then a1
        assertEquals(listOf("a2xxxxxxxxx", "b1xxxxxxxxx", "a1xxxxxxxxx"), out.map { it.title })
        for (i in 1 until out.size) assertTrue(ShortsSpread.key(out[i]) != ShortsSpread.key(out[i - 1]) || out.size == 1)
    }

    @Test fun reorderLeavesSingleItemAndEmptyAlone() {
        val one = listOf(clip("a1xxxxxxxxx", "a", 1))
        assertTrue(ShortsDiscover.reorder(one) === one)
        assertTrue(ShortsDiscover.reorder(emptyList()).isEmpty())
    }

    // ---- reason counting ----
    @Test fun classifyReasonsAndFormatStats() {
        assertEquals(ChannelDates.REASON_NO_UC, ChannelDates.classify(false, false, null, false, null, 0))
        assertEquals(ChannelDates.REASON_COOLDOWN, ChannelDates.classify(true, true, null, false, null, 0))
        assertEquals(ChannelDates.REASON_TIMEOUT, ChannelDates.classify(true, false, null, true, null, 0))
        assertEquals("HTTP 429", ChannelDates.classify(true, false, 429, false, null, 0))
        assertEquals("HTTP 403", ChannelDates.classify(true, false, 403, false, "<html>sorry</html>", 0))
        assertEquals(ChannelDates.REASON_PARSE, ChannelDates.classify(true, false, 200, false, "<html>login</html>", 0))
        assertNull(ChannelDates.classify(true, false, 200, false, "<feed><entry></entry></feed>", 0)) // empty but valid feed
        assertNull(ChannelDates.classify(true, false, 200, false, "<feed>", 3))
        assertTrue(ChannelDates.isTimeout(java.net.SocketTimeoutException("timeout")))
        assertEquals(403, ChannelDates.httpCodeOf(IllegalStateException("feed 403")))
        val line = ChannelDates.formatStats(5, mapOf("HTTP 429" to 2, "no UC id" to 1, "timeout" to 1))
        assertEquals("Shorts ฟีดวันลง: สำเร็จ 5 ช่อง · ล้มเหลว 4 ช่อง (HTTP 429 ×2 · no UC id · timeout)", line)
        assertEquals("Shorts ฟีดวันลง: สำเร็จ 8 ช่อง · ล้มเหลว 0 ช่อง", ChannelDates.formatStats(8, emptyMap()))
    }

    @Test fun wiring() {
        val feed = kt("ShortsFeed.kt")
        assertTrue(feed.contains("ShortsDiscover.firstPageReady"))
        assertTrue(feed.contains("Shorts ฟีดวันลง") || feed.contains("formatStats") || feed.contains("logFeed()"))
        assertTrue(feed.contains("applyCachedDates"))
        assertTrue(kt("ShortsController.kt").contains("applyDatesAndResort"))
        assertTrue(kt("ShortsPagerAdapter.kt").contains("applyDatesAndResort"))
        assertTrue(kt("ShortsDiscover.kt").contains("fun reorder("))
        assertFalse(kt("ShortsPagerAdapter.kt").contains("setOnLongClickListener"))
        val script = File("/workspace/yt-classic/ci-autopush.sh").readText()
        assertTrue(script.contains("6.3.6a") || script.contains("Letter suffixes"))
        assertFalse("script must not require digits-only versions", script.contains("^[0-9.]+$"))
    }

    @Test fun versionIs636a() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        assertTrue(g.contains("versionName = \"6.3.6a\""))
        assertTrue(g.contains("versionCode = 7037"))
    }
}
