package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

class Features614Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()
    private fun layout(name: String) = File(main, "res/layout/$name")

    private fun clip(id: String, title: String = id) = VideoItem(
        url = "https://www.youtube.com/shorts/$id",
        title = title, channel = "ch", channelUrl = "https://www.youtube.com/channel/c",
        thumb = null, avatar = null, durationSec = 12, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0,
        shortForm = true,
    )

    @Test fun includeAndMergeAreNotSafeLayoutRoots() {
        assertFalse(ShortsLayoutRules.canInflateAsLayoutRoot("include"))
        assertFalse(ShortsLayoutRules.canInflateAsLayoutRoot("merge"))
        assertFalse(ShortsLayoutRules.canInflateAsLayoutRoot(null))
        assertFalse(ShortsLayoutRules.canInflateAsLayoutRoot(""))
        assertTrue(ShortsLayoutRules.canInflateAsLayoutRoot("FrameLayout"))
        assertTrue(ShortsLayoutRules.canInflateAsLayoutRoot("androidx.viewpager2.widget.ViewPager2"))
        assertEquals("include", ShortsLayoutRules.rootTag("""<?xml version="1.0" encoding="utf-8"?>
<include xmlns:android="http://schemas.android.com/apk/res/android" layout="@layout/shorts_feed"/>"""))
        assertEquals("FrameLayout", ShortsLayoutRules.rootTag("""<?xml version="1.0"?>
<FrameLayout xmlns:android="http://schemas.android.com/apk/res/android" android:id="@+id/shortsRoot"/>"""))
    }

    @Test fun shortsLayoutsInflatedByUiHaveARealViewRoot() {
        val feed = layout("shorts_feed.xml").readText()
        assertTrue(ShortsLayoutRules.canInflateAsLayoutRoot(ShortsLayoutRules.rootTag(feed)))
        assertEquals("LinearLayout", ShortsLayoutRules.rootTag(feed))
        // The 6.0.13 wrappers used <include> as the root (InflateException on setContentView / fragment inflate).
        assertFalse(layout("activity_shorts.xml").exists())
        assertFalse(layout("fragment_shorts.xml").exists())
        val host = layout("shorts_host.xml").readText()
        assertTrue(ShortsLayoutRules.canInflateAsLayoutRoot(ShortsLayoutRules.rootTag(host)))
        assertFalse(ShortsLayoutRules.rootTag(host) == "include")
        assertTrue(host.contains("@layout/shorts_feed"))
        assertTrue(host.contains("bottomNav"))
        val act = src("java/com/bear/ytclassic/ShortsActivity.kt")
        assertTrue(act.contains("R.layout.shorts_host"))
        assertFalse(act.contains("R.layout.activity_shorts"))
        assertFalse(act.contains("R.layout.fragment_shorts"))
        val frag = src("java/com/bear/ytclassic/ShortsFragment.kt")
        assertTrue(frag.contains("R.layout.shorts_feed"))
        assertFalse(frag.contains("R.layout.fragment_shorts"))
        assertTrue(act.contains("ShortsCrashGuard"))
        assertTrue(frag.contains("ShortsCrashGuard"))
        assertTrue(src("java/com/bear/ytclassic/ShortsCrashGuard.kt").contains("เปิด Shorts ไม่สำเร็จ"))
    }

    @Test fun mixerSkipsSeenAndHistoryThenShufflesDeterministically() {
        val a = listOf(clip("aaaaaaaaaa1", "a"), clip("aaaaaaaaaa2", "b"))
        val b = listOf(clip("aaaaaaaaaa2", "b-dup"), clip("aaaaaaaaaa3", "c"))
        val seen = ShortsMixer.seenSet(session = listOf("https://www.youtube.com/shorts/aaaaaaaaaa1"), historyUrls = emptyList())
        val first = ShortsMixer.mix(listOf(a, b), seen, Random(1))
        val again = ShortsMixer.mix(listOf(a, b), seen, Random(1))
        assertEquals(listOf("b", "c"), first.map { it.title })
        assertEquals(first.map { it.url }, again.map { it.url })
        val withHistory = ShortsMixer.seenSet(emptyList(), listOf("https://www.youtube.com/shorts/aaaaaaaaaa3"))
        val left = ShortsMixer.mix(listOf(a, b), withHistory, Random(2))
        assertEquals(setOf("a", "b"), left.map { it.title }.toSet())
        assertTrue(ShortsMixer.mix(listOf(a), setOf(a[0].url, a[1].url), Random(0)).isEmpty())
    }

    @Test fun seenSetUnionsSessionAndHistory() {
        val s = ShortsMixer.seenSet(listOf("s1", "s2"), listOf("s2", "h1"))
        assertEquals(setOf("s1", "s2", "h1"), s)
    }

    @Test fun feedWiringUsesShuffledMixAndSkipsWatched() {
        val feed = src("java/com/bear/ytclassic/ShortsFeed.kt")
        assertTrue(feed.contains("ShortsDiscover.composePage"))
        assertTrue(feed.contains("relatedItems"))
        assertTrue(feed.contains("finishedShorts"))
        assertTrue(feed.contains("ChannelTabs.SHORTS"))
        assertTrue(feed.contains("watchedChannelUrls"))
        assertFalse(feed.contains("trendingPager"))
        assertTrue(src("java/com/bear/ytclassic/ShortsController.kt").contains("ShortsSeen.mark"))
        assertTrue(src("java/com/bear/ytclassic/ShortsController.kt").contains("attachDiscover"))
        val gradle = File(this.main.parentFile.parentFile, "build.gradle.kts").readText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
    }
}
