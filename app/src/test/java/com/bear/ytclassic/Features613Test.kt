package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features613Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()

    private fun clip(id: String, shortForm: Boolean = true, kind: Int = 0) = VideoItem(
        url = "https://www.youtube.com/shorts/$id",
        title = id, channel = "ch", channelUrl = "https://www.youtube.com/channel/c",
        thumb = null, avatar = null, durationSec = 12, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0,
        kind = kind, shortForm = shortForm,
    )

    @Test fun shareUrlFromWatchAndShortsAndBare() {
        assertEquals("https://www.youtube.com/shorts/abcdefghijk", ShortsLogic.shareUrl("https://www.youtube.com/watch?v=abcdefghijk"))
        assertEquals("https://www.youtube.com/shorts/abcdefghijk", ShortsLogic.shareUrl("https://www.youtube.com/shorts/abcdefghijk"))
        assertEquals("https://www.youtube.com/shorts/abcdefghijk", ShortsLogic.shareUrl("https://youtu.be/abcdefghijk"))
        assertEquals("https://www.youtube.com/shorts/abcdefghijk", ShortsLogic.shareUrl("https://m.youtube.com/watch?v=abcdefghijk&t=4"))
        assertEquals("https://example.com/nope", ShortsLogic.shareUrl("https://example.com/nope"))
        assertEquals("abcdefghijk", ShortsLogic.videoId("https://www.youtube.com/embed/abcdefghijk"))
    }

    @Test fun doubleTapAlwaysLikesAndNeverUnlikes() {
        assertEquals(Likes.LIKE, ShortsLogic.afterDoubleTapLike(0))
        assertEquals(Likes.LIKE, ShortsLogic.afterDoubleTapLike(Likes.LIKE))
        assertEquals(Likes.LIKE, ShortsLogic.afterDoubleTapLike(Likes.DISLIKE))
        assertTrue(ShortsLogic.heartFilled(Likes.LIKE))
        assertFalse(ShortsLogic.heartFilled(0))
        assertFalse(ShortsLogic.heartFilled(Likes.DISLIKE))
    }

    @Test fun startIndexByUrlAndClamp() {
        val items = listOf(clip("aaa"), clip("bbb"), clip("ccc"))
        assertEquals(1, ShortsLogic.startIndex(items, "https://www.youtube.com/shorts/bbb", 0))
        assertEquals(0, ShortsLogic.startIndex(items, "https://www.youtube.com/shorts/missing", 0))
        assertEquals(2, ShortsLogic.startIndex(items, null, 99))
        assertEquals(0, ShortsLogic.startIndex(emptyList(), "x", 3))
    }

    @Test fun interleaveRoundRobinAndDedupe() {
        val a = listOf(clip("a1"), clip("a2"), clip("shared"))
        val b = listOf(clip("shared"), clip("b1"))
        val c = listOf(clip("c1", kind = 1), clip("c2"))
        val out = ShortsLogic.interleave(listOf(a, b, c))
        assertEquals(listOf("a1", "shared", "c2", "a2", "b1"), out.map { it.title })
    }

    @Test fun shouldLoadMoreNearEnd() {
        assertTrue(ShortsLogic.shouldLoadMore(7, 10, true))
        assertFalse(ShortsLogic.shouldLoadMore(0, 10, true))
        assertFalse(ShortsLogic.shouldLoadMore(9, 10, false))
        assertFalse(ShortsLogic.shouldLoadMore(0, 0, true))
    }

    @Test fun pickQualityPrefersWantThenAutoThen720() {
        val heights = listOf(360, 480, 720, 1080, Int.MAX_VALUE)
        assertEquals(2, ShortsLogic.pickQualityIndex(heights, want = 720))
        assertEquals(3, ShortsLogic.pickQualityIndex(heights, want = 1440))
        assertEquals(4, ShortsLogic.pickQualityIndex(heights, want = 0))
        assertEquals(1, ShortsLogic.pickQualityIndex(listOf(360, 480), want = 0))
        assertEquals(0, ShortsLogic.pickQualityIndex(listOf(720, 1080), want = 0))
        assertEquals(0, ShortsLogic.pickQualityIndex(emptyList(), want = 720))
    }

    @Test fun miniPlayerHiddenWhileShortsOpen() {
        assertFalse(MiniPlayerBar.shouldShow(pip = false, watchForeground = false, hasItem = true, shortsForeground = true))
        assertTrue(MiniPlayerBar.shouldShow(pip = false, watchForeground = false, hasItem = true, shortsForeground = false))
    }

    @Test fun settingsDefaultOnAndWiring() {
        val db = src("java/com/bear/ytclassic/Db.kt")
        assertTrue(db.contains("b(\"show_shorts_tab\", true)"))
        val settings = src("java/com/bear/ytclassic/SettingsActivity.kt") + src("java/com/bear/ytclassic/SettingsPages.kt")
        assertTrue(settings.contains("แสดงแท็บ Shorts ที่แถบด้านล่าง"))
        val menu = src("res/menu/bottom_nav.xml")
        val home = menu.indexOf("nav_home")
        val shorts = menu.indexOf("nav_shorts")
        val subs = menu.indexOf("nav_subs")
        val library = menu.indexOf("nav_library")
        assertTrue(home >= 0 && shorts > home && subs > shorts && library > subs)
        val mainKt = src("java/com/bear/ytclassic/MainActivity.kt")
        assertTrue(mainKt.contains("Prefs.showShortsTab"))
        assertTrue(mainKt.contains("ShortsFragment"))
        assertTrue(mainKt.contains("isShortClip()"))
        val open = src("java/com/bear/ytclassic/VideoMenu.kt")
        assertTrue(open.contains("ShortsNav.open"))
        val channel = src("java/com/bear/ytclassic/ChannelActivity.kt")
        assertTrue(channel.contains("ShortsNav.open"))
        val search = src("java/com/bear/ytclassic/SearchActivity.kt")
        assertTrue(search.contains("ShortsNav.open"))
        val repo = src("java/com/bear/ytclassic/Repo.kt")
        assertTrue(repo.contains("searchItems"))
        val feed = src("java/com/bear/ytclassic/ShortsFeed.kt")
        assertTrue(feed.contains("ChannelTabs.SHORTS"))
        assertTrue(feed.contains("watchedChannelUrls"))
        assertFalse(feed.contains("FALLBACK_QUERY"))
        assertFalse(feed.contains("getShortsFeed"))
        assertTrue(feed.contains("0.27.1 has no YouTube Shorts kiosk"))
        val playback = src("java/com/bear/ytclassic/ShortsPlayback.kt")
        assertTrue(playback.contains("REPEAT_MODE_ONE"))
        assertTrue(playback.contains("pauseIfPlaying"))
        val adapter = src("java/com/bear/ytclassic/ShortsPagerAdapter.kt")
        assertTrue(adapter.contains("setIsLongpressEnabled(false)"))
        assertTrue(adapter.contains("shareUrl(ShortsLogic.shareUrl"))
        assertTrue(adapter.contains("afterDoubleTapLike"))
        assertTrue(adapter.contains("Likes.toggle"))
        val act = src("java/com/bear/ytclassic/ShortsActivity.kt")
        assertTrue(act.contains("finish()"))
        assertFalse(act.contains("class ShortsActivity : YtActivity"))
        val gradle = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
    }
}
