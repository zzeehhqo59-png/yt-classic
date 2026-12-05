package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features634Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun kt(name: String) = File(main, "java/com/bear/ytclassic/$name").readText()

    private fun clip(id: String, ch: String, ms: Long = 0) = VideoItem(
        url = "https://www.youtube.com/shorts/$id", title = id, channel = ch, channelUrl = "https://www.youtube.com/@$ch",
        thumb = "t", avatar = null, durationSec = 15, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0, shortForm = true, uploadedMs = ms,
    )

    private val feed = """<?xml version="1.0" encoding="UTF-8"?>
<feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom">
 <yt:channelId>LA_DiR1FfKNvjuUpBHmylQ</yt:channelId>
 <title>NASA</title>
 <published>2008-06-03T18:44:30+00:00</published>
 <entry>
  <id>yt:video:Lbnb_HZP9io</id>
  <yt:videoId>Lbnb_HZP9io</yt:videoId>
  <yt:channelId>UCLA_DiR1FfKNvjuUpBHmylQ</yt:channelId>
  <title>Europa &amp; more</title>
  <published>2026-12-03T20:59:53+00:00</published>
  <updated>2026-12-04T02:21:52+00:00</updated>
 </entry>
 <entry>
  <yt:videoId>abcdefghij1</yt:videoId>
  <published>2026-12-01T10:00:00+07:00</published>
 </entry>
 <entry>
  <yt:videoId>broken00000</yt:videoId>
  <published>not a date</published>
 </entry>
 <entry>
  <published>2026-11-01T10:00:00+00:00</published>
 </entry>
</feed>"""

    // ---- RSS parse ----
    @Test fun parsesVideoIdAndPublishedPerEntry() {
        val m = ChannelDates.parse(feed)
        assertEquals(2, m.size) // the feed-level <published> (2008) and bad entries are ignored
        assertEquals(java.time.Instant.parse("2026-12-03T20:59:53Z").toEpochMilli(), m["Lbnb_HZP9io"])
        assertEquals(java.time.Instant.parse("2026-12-01T03:00:00Z").toEpochMilli(), m["abcdefghij1"])
        assertTrue(m.keys.first() == "Lbnb_HZP9io") // feed order kept
    }

    @Test fun parseIsBoundedAndSurvivesGarbage() {
        val many = buildString {
            append("<feed>")
            for (i in 0 until 200) append("<entry><yt:videoId>v${i}xxxxxxxx</yt:videoId><published>2026-12-03T20:59:53+00:00</published></entry>")
            append("</feed>")
        }
        assertEquals(ChannelDates.MAX_ENTRIES, ChannelDates.parse(many).size)
        assertTrue(ChannelDates.parse("").isEmpty())
        assertTrue(ChannelDates.parse("<entry><yt:videoId>abc").isEmpty())
        assertTrue(ChannelDates.parse("<html>blocked</html>").isEmpty())
    }

    @Test fun channelIdFromUrls() {
        assertEquals("UCLA_DiR1FfKNvjuUpBHmylQ", ChannelDates.channelId("https://www.youtube.com/channel/UCLA_DiR1FfKNvjuUpBHmylQ"))
        assertNull(ChannelDates.channelId("https://www.youtube.com/@nasa"))
        assertNull(ChannelDates.channelId(null))
    }

    @Test fun applyFillsOnlyMissingDates() {
        val items = listOf(clip("Lbnb_HZP9io", "a"), clip("other000000", "a"), clip("abcdefghij1", "a", 7))
        val out = ChannelDates.apply(items, ChannelDates.parse(feed))
        assertTrue(out[0].uploadedMs > 0)
        assertEquals(0L, out[1].uploadedMs) // not in the feed: stays undated
        assertEquals(7L, out[2].uploadedMs) // existing date wins
        assertTrue(ChannelDates.apply(items, emptyMap()) === items)
    }

    @Test fun cacheIsBoundedByChannels() {
        ChannelDates.clear()
        repeat(ChannelDates.MAX_CHANNELS + 40) { ChannelDates.store("UC$it", true, mapOf("v" to 1L), 0) }
        assertEquals(ChannelDates.MAX_CHANNELS, ChannelDates.cacheSize())
        ChannelDates.clear()
        assertEquals(0, ChannelDates.cacheSize())
    }

    // ---- open tab cap ----
    @Test fun neverMoreThanEightTabsOpen() {
        assertEquals(8, ShortsDiscover.OPEN_MAX)
        var open = 0
        var queued = 100
        var peak = 0
        repeat(500) { step ->
            val n = ShortsDiscover.toOpen(open, queued)
            open += n; queued -= n
            peak = maxOf(peak, open)
            assertTrue(open <= ShortsDiscover.OPEN_MAX)
            if (step % 3 == 0 && open > 0) open-- // a drained tab is retired
        }
        assertEquals(8, peak)
        assertEquals(0, ShortsDiscover.toOpen(8, 50))
        assertEquals(3, ShortsDiscover.toOpen(5, 50))
        assertEquals(2, ShortsDiscover.toOpen(0, 2))
        assertEquals(0, ShortsDiscover.toOpen(12, 5))
    }

    @Test fun pagerUsesBoundedOpenAndRetires() {
        val s = kt("ShortsFeed.kt")
        assertTrue(s.contains("ShortsDiscover.toOpen(open.size, queue.size)"))
        assertTrue(s.contains("private fun retire()"))
        assertFalse(s.contains("for (ch in subs) runCatching")) // 6.3.3 opened every channel up front
        assertTrue(s.contains("ช่องที่เปิด"))
        assertTrue(s.contains("รู้เวลาอัปโหลด"))
        assertFalse(File(main, "java/com/bear/ytclassic/ShortsDates.kt").exists()) // no per-clip StreamInfo lookups
        assertFalse(s.contains("ShortsDates."))
        assertTrue(ShortsStreamCache.CAP <= 12)
    }

    @Test fun controllerReleaseStopsFreshInsertAndPager() {
        val c = kt("ShortsController.kt")
        val rel = c.substring(c.indexOf("fun release()"), c.indexOf("override fun pagerLeftIdle"))
        assertTrue(rel.contains("freshJob?.cancel()"))
        assertTrue(rel.contains("ShortsFeed.releaseDiscover(feed)"))
    }

    // ---- merge with partial dates ----
    @Test fun mergeWithPartialDatesKeepsDatedFirstAndTabOrder() {
        val a = listOf(clip("a1xxxxxxxxx", "a", 100), clip("a2xxxxxxxxx", "a")) // second one older than the feed window
        val b = listOf(clip("b1xxxxxxxxx", "b")) // channel whose feed failed: fully undated
        val c = listOf(clip("c1xxxxxxxxx", "c", 50), clip("c2xxxxxxxxx", "c"))
        val p = ShortsDiscover.newestFirst(listOf(a, b, c), emptySet())
        assertEquals(listOf("a1xxxxxxxxx", "c1xxxxxxxxx"), p.items.take(2).map { it.title })
        assertEquals(5, p.items.size)
        val rest = p.items.drop(2).map { it.title }
        assertEquals(setOf("a2xxxxxxxxx", "b1xxxxxxxxx", "c2xxxxxxxxx"), rest.toSet())
        for (i in 1 until p.items.size) assertTrue(ShortsSpread.key(p.items[i]) != ShortsSpread.key(p.items[i - 1]))
    }

    // ---- batched prefs ----
    @Test fun frequentPrefsWritesAreBatched() {
        assertTrue(kt("ShortsSeen.kt").contains("PrefsBatch.putString"))
        assertFalse(kt("ShortsSeen.kt").contains(".apply()"))
        assertTrue(kt("ShortsSaved.kt").contains("PrefsBatch.putString"))
        assertTrue(kt("App.kt").contains("PrefsBatch.flush()"))
        assertTrue(PrefsBatch.DELAY_MS >= 1_000)
    }

    @Test fun versionIs634() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        val code = Regex("versionCode = (\\d+)").find(g)!!.groupValues[1].toInt()
        assertTrue(code >= 7034)
    }
}
