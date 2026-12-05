package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features618Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()
    private fun layout(name: String) = File(main, "res/layout/$name").readText()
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

    @Test fun statusStripSitsAboveTheVideo() {
        assertEquals(80, ShortsInsets.statusStripHeight(80, 0))
        assertEquals(96, ShortsInsets.statusStripHeight(80, 96))
        assertEquals(0, ShortsInsets.statusStripHeight(0, 0))
        assertEquals(0, ShortsInsets.statusStripHeight(-1, -4))
        val feed = layout("shorts_feed.xml")
        assertEquals("LinearLayout", ShortsLayoutRules.rootTag(feed))
        assertTrue(feed.contains("shortsStatusStrip"))
        assertTrue(feed.contains("shortsPager"))
        assertTrue(feed.indexOf("shortsStatusStrip") < feed.indexOf("shortsPager"))
        assertTrue(src("java/com/bear/ytclassic/ShortsController.kt").contains("ShortsInsets.statusStripHeight"))
        assertFalse(src("java/com/bear/ytclassic/ShortsController.kt").contains("ShortsInsets.topPadding"))
        val mainAct = src("java/com/bear/ytclassic/MainActivity.kt")
        assertTrue(mainAct.contains("padForSystemBars(top = { !shortsTabOn })"))
        val hostKt = src("java/com/bear/ytclassic/ShortsActivity.kt")
        assertTrue(hostKt.contains("padForSystemBars(top = { false })"))
        assertTrue(hostKt.contains("show(WindowInsetsCompat.Type.navigationBars())"))
        assertFalse(hostKt.contains("hide(WindowInsetsCompat.Type.navigationBars())"))
        assertFalse(hostKt.contains("hideSystemBars"))
    }

    @Test fun shortsOpensInTheMainTabOrAHostWithTheSameBottomNav() {
        val nav = src("java/com/bear/ytclassic/ShortsNav.kt")
        assertTrue(nav.contains("Prefs.showShortsTab"))
        assertTrue(nav.contains("openShortsInTab"))
        assertTrue(nav.contains("ShortsActivity"))
        assertTrue(src("java/com/bear/ytclassic/MainActivity.kt").contains("fun openShortsInTab"))
        assertTrue(src("java/com/bear/ytclassic/MainActivity.kt").contains("openFromNav"))
        assertTrue(src("java/com/bear/ytclassic/ShortsFragment.kt").contains("fun openFromNav"))
        assertTrue(src("java/com/bear/ytclassic/ShortsFragment.kt").contains("ShortsSession.take"))
        val act = src("java/com/bear/ytclassic/ShortsActivity.kt")
        assertTrue(act.contains("R.layout.shorts_host"))
        assertTrue(act.contains("R.id.bottomNav"))
        assertTrue(act.contains("FLAG_ACTIVITY_CLEAR_TOP"))
        assertTrue(act.contains("FLAG_ACTIVITY_SINGLE_TOP"))
        assertTrue(act.contains("goMain"))
        assertTrue(act.contains("putExtra(\"tab\""))
        assertFalse(act.contains("class ShortsActivity : YtActivity"))
        val mainAct = src("java/com/bear/ytclassic/MainActivity.kt")
        assertTrue(mainAct.contains("\"home\""))
        assertTrue(mainAct.contains("\"shorts\""))
        assertTrue(mainAct.contains("\"subs\""))
        assertTrue(mainAct.contains("\"library\""))
        val host = layout("shorts_host.xml")
        assertFalse(ShortsLayoutRules.rootTag(host) == "include")
        assertTrue(ShortsLayoutRules.canInflateAsLayoutRoot(ShortsLayoutRules.rootTag(host)))
        assertTrue(host.contains("@layout/shorts_feed"))
        assertTrue(host.contains("@menu/bottom_nav"))
        assertTrue(host.contains("@+id/bottomNav"))
        // Every launch site still goes through ShortsNav (routing decides tab vs activity).
        assertTrue(src("java/com/bear/ytclassic/VideoMenu.kt").contains("ShortsNav.open"))
        assertTrue(src("java/com/bear/ytclassic/ChannelActivity.kt").contains("ShortsNav.open"))
        assertTrue(src("java/com/bear/ytclassic/SearchActivity.kt").contains("ShortsNav.open"))
        assertTrue(src("java/com/bear/ytclassic/MainActivity.kt").contains("ShortsNav.open"))
    }

    @Test fun sessionTakeIsOnceAndChromeStaysShared() {
        ShortsSession.start(
            listOf(
                VideoItem(
                    url = "https://www.youtube.com/shorts/abcdefghijk",
                    title = "a", channel = "ch", channelUrl = "https://www.youtube.com/channel/c",
                    thumb = null, avatar = null, durationSec = 12, views = 1, age = "",
                    live = false, upcoming = false, members = false, scheduledEpochMs = 0,
                    shortForm = true,
                ),
            ),
            0,
            null,
        )
        assertTrue(ShortsSession.pending)
        val first = ShortsSession.take()
        assertTrue(first != null && first.items.size == 1)
        assertFalse(ShortsSession.pending)
        assertTrue(ShortsSession.take() == null)
        assertTrue(ShortsSession.current() != null)
        val adapter = src("java/com/bear/ytclassic/ShortsPagerAdapter.kt")
        assertTrue(adapter.contains("h.avatar.setOnClickListener"))
        assertTrue(adapter.contains("h.name.setOnClickListener"))
        assertTrue(adapter.contains("openChannel"))
        assertTrue(adapter.contains("ShortsPlayback.owner(item)"))
        assertTrue(src("java/com/bear/ytclassic/ShortsMenu.kt").contains("qualityMenuLabel"))
        assertTrue(src("java/com/bear/ytclassic/ShortsComments.kt").contains("show"))
        assertTrue(src("java/com/bear/ytclassic/ShortsTap.kt").contains("onConfirmedTap"))
        assertFalse(adapter.contains("setOnLongClickListener"))
        assertFalse(src("java/com/bear/ytclassic/ShortsActivity.kt").contains("setOnLongClickListener"))
        assertFalse(src("java/com/bear/ytclassic/ShortsFragment.kt").contains("setOnLongClickListener"))
        val gradle = gradleText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
        assertFalse(gradle.contains("layoutRootCheck"))
    }
}
