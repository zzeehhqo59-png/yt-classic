package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features616Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()
    private fun layout(name: String) = File(main, "res/layout/$name").readText()
    private fun gradleText(): String {
        val a = File(main.parentFile, "build.gradle.kts")
        val b = File(main.parentFile.parentFile, "build.gradle.kts")
        return (if (a.exists()) a else b).readText()
    }

    @Test fun autoQualityLabelHidesSentinelAndUnknown() {
        assertNull(ShortsClip.displayedHeight(0))
        assertNull(ShortsClip.displayedHeight(Int.MAX_VALUE))
        assertNull(ShortsClip.displayedHeight(Playback.AUTO))
        assertEquals(720, ShortsClip.displayedHeight(720))
        assertEquals("อัตโนมัติ", ShortsClip.qualityMenuLabel(false, Int.MAX_VALUE))
        assertEquals("อัตโนมัติ", ShortsClip.qualityMenuLabel(false, Playback.AUTO))
        assertEquals("อัตโนมัติ", ShortsClip.qualityMenuLabel(false, 0))
        assertEquals("อัตโนมัติ (720p)", ShortsClip.qualityMenuLabel(false, 720))
        assertEquals("1080p", ShortsClip.qualityMenuLabel(true, 1080))
        assertEquals("อัตโนมัติ", ShortsClip.qualityMenuLabel(true, Int.MAX_VALUE))
        val leaked = ShortsClip.qualityChoices(listOf(Playback.AUTO, 360, 720, 1080), autoIndex = 0)
        assertTrue(leaked.none { "2147483647" in it.label })
        assertTrue(leaked.none { it.label.matches(Regex("""\d{7,}p""")) })
        assertEquals("อัตโนมัติ", leaked.first().label)
        assertEquals(listOf(360, 720, 1080), leaked.drop(1).map { it.label.removeSuffix("p").toInt() })
        val withPlaying = ShortsClip.qualityChoices(listOf(Playback.AUTO, 360, 720), autoIndex = 0, playingHeight = 720)
        assertEquals("อัตโนมัติ (720p)", withPlaying.first().label)
    }

    @Test fun shortsTabHidesMainAppBarAndPadsStatusBar() {
        val mainAct = src("java/com/bear/ytclassic/MainActivity.kt")
        assertTrue(mainAct.contains("applyChrome"))
        assertTrue(mainAct.contains("R.id.topBar"))
        assertTrue(mainAct.contains("View.GONE"))
        assertTrue(mainAct.contains("padForSystemBars(top = { !shortsTabOn })"))
        assertTrue(src("java/com/bear/ytclassic/Insets.kt").contains("top: () -> Boolean"))
        val feed = layout("shorts_feed.xml")
        assertTrue(feed.contains("shortsTopBar"))
        assertTrue(src("java/com/bear/ytclassic/ShortsController.kt").contains("ShortsInsets.statusStripHeight"))
        assertFalse(mainAct.contains("setOnLongClickListener"))
    }

    @Test fun menuHasLeadingIconsAndRightAlignedQuality() {
        val menu = layout("sheet_shorts_menu.xml")
        assertFalse(ShortsLayoutRules.rootTag(menu) == "include")
        assertTrue(menu.contains("ic_shorts_desc"))
        assertTrue(menu.contains("ic_shorts_clear"))
        assertTrue(menu.contains("ic_cc"))
        assertTrue(menu.contains("ic_settings"))
        assertTrue(menu.contains("ic_shorts_hide"))
        assertTrue(menu.contains("ic_shorts_hide_channel"))
        assertTrue(menu.contains("menuQualityValue"))
        assertTrue(menu.contains("ic_chevron_right"))
        assertFalse(menu.contains("รายงาน"))
        assertFalse(menu.contains("ส่งความคิดเห็น"))
        val kt = src("java/com/bear/ytclassic/ShortsMenu.kt")
        assertTrue(kt.contains("playingHeight()"))
        assertTrue(kt.contains("qualityMenuLabel"))
        val playback = src("java/com/bear/ytclassic/ShortsPlayback.kt")
        assertTrue(playback.contains("fun playingHeight"))
        assertTrue(playback.contains("displayedHeight"))
        val gradle = gradleText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
        assertFalse(gradle.contains("layoutRootCheck"))
    }
}
