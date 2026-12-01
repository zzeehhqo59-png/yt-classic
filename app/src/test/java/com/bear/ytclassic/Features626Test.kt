package com.bear.ytclassic

import com.google.android.exoplayer2.text.Cue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features626Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()
    private fun gradleText(): String {
        val dir = main.parentFile ?: return ""
        val a = File(dir, "build.gradle.kts")
        val b = File(dir.parentFile, "build.gradle.kts")
        return when {
            a.exists() -> a.readText()
            b.exists() -> b.readText()
            else -> ""
        }
    }

    private fun clip(url: String, title: String = url) = VideoItem(
        url = url, title = title, channel = "c", channelUrl = "https://ch",
        thumb = "t", avatar = "a", durationSec = 15, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0, shortForm = true,
    )

    @Test fun versionIsPinnedInGradle() {
        val gradle = gradleText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
    }

    @Test fun positionsAreOnlyAtTheBottom() {
        assertEquals(3, Captions.posNames.size)
        assertFalse(Captions.posNames.toList().any { it == "กลางจอ" })
        assertEquals("ด้านล่างซ้าย", Captions.posNames[Captions.POS_LEFT])
        assertEquals("ด้านล่างกลางจอ", Captions.posNames[Captions.POS_CENTER])
        assertEquals("ด้านล่างขวา", Captions.posNames[Captions.POS_RIGHT])
        assertEquals(Captions.POS_CENTER, Captions.POS_BOTTOM)
        for (pos in listOf(Captions.POS_LEFT, Captions.POS_CENTER, Captions.POS_RIGHT)) {
            val p = Captions.placement(pos)
            assertEquals(0.92f, p.line, 0f)
            assertEquals(Cue.LINE_TYPE_FRACTION, p.lineType)
            assertEquals(Cue.ANCHOR_TYPE_END, p.lineAnchor)
            assertTrue("line must stay in the bottom band, was ${p.line}", p.line >= 0.85f)
        }
        val left = Captions.placement(Captions.POS_LEFT)
        assertEquals(0.02f, left.position, 0f)
        assertEquals(Cue.ANCHOR_TYPE_START, left.positionAnchor)
        val mid = Captions.reposition(
            Cue.Builder().setText("x").setLine(0.5f, Cue.LINE_TYPE_FRACTION).build(),
            Captions.POS_CENTER,
        )
        assertEquals(0.92f, mid.line, 0f)
        assertEquals(0.5f, mid.position, 0f)
        val prefs = src("java/com/bear/ytclassic/Db.kt")
        assertTrue(prefs.contains("migrateCcPos"))
        assertTrue(prefs.contains("cc_pos_bottom"))
    }

    @Test fun savedBatchRoundTripAndMerge() {
        val items = listOf(clip("https://youtu.be/aaaaaaaaaaa", "one"), clip("https://youtu.be/bbbbbbbbbbb", "two"))
        val back = ShortsSaved.decode(ShortsSaved.encode(items))
        assertEquals(2, back.size)
        assertEquals("https://youtu.be/aaaaaaaaaaa", back[0].url)
        assertEquals("one", back[0].title)
        assertEquals("c", back[0].channel)
        assertTrue(back[0].shortForm)
        val merged = ShortsSaved.merge(items, listOf(clip("https://youtu.be/ccccccccccc", "new")) + items)
        assertEquals("https://youtu.be/ccccccccccc", merged[0].url)
        assertEquals(3, merged.size)
        assertTrue(src("java/com/bear/ytclassic/ShortsController.kt").contains("ShortsSaved.load()"))
        assertTrue(src("java/com/bear/ytclassic/ShortsController.kt").contains("refreshDiscover"))
        assertTrue(src("java/com/bear/ytclassic/ShortsController.kt").contains("tap-to-play"))
    }

    @Test fun emptyFirstPageShowsRetryNotSpinner() {
        val c = src("java/com/bear/ytclassic/ShortsController.kt")
        assertTrue(c.contains("ShortsLogic.RETRY_MESSAGE"))
        assertTrue(c.contains("ShortsFeed.failMessage()"))
        assertFalse(
            "empty first page must not keep the spinner just because hasMore is still true",
            c.contains("showChrome(loading = true, error = null, empty = false)") && c.contains("if (first.isEmpty())"),
        )
        val logic = src("java/com/bear/ytclassic/ShortsLogic.kt")
        assertTrue(logic.contains("ตรวจสอบอินเทอร์เน็ตแล้วกดลองอีกครั้ง"))
        val feed = src("java/com/bear/ytclassic/ShortsFeed.kt")
        assertTrue(feed.contains("ShortsFeed.lastFail"))
        assertFalse(feed.contains("FILL_FILTER"))
        assertFalse(feed.contains("HASH_QUERY"))
        assertFalse(feed.contains("FALLBACK_QUERY"))
        assertFalse(feed.contains("trendingPager"))
        assertFalse(feed.contains("last resort"))
        val disc = src("java/com/bear/ytclassic/ShortsDiscover.kt")
        assertTrue(disc.contains("FIRST_WAIT_MS = 6_000L"))
        assertFalse(disc.contains("FIRST_WAIT_MS = 60_000L"))
        assertFalse(feed.contains("if (pages == 0) emptyList()"))
        assertTrue(feed.contains("val subItems = drain(subBuf)"))
        assertTrue(feed.contains("sourcesDone"))
        assertTrue(feed.contains("!sourcesDone"))
    }
}
