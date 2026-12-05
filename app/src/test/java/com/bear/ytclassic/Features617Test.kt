package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features617Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()
    private fun layout(name: String) = File(main, "res/layout/$name").readText()
    private fun gradleText(): String {
        val dir = main.parentFile
        val a = File(dir, "build.gradle.kts")
        val b = File(dir.parentFile, "build.gradle.kts")
        return when {
            a.exists() -> a.readText()
            b.exists() -> b.readText()
            else -> ""
        }
    }

    @Test fun leftoverTopInsetIsPassedToChildren() {
        val bars = ShortsInsets.Sides(left = 0, top = 80, right = 0, bottom = 48)
        // Tab path: root applies left/right/bottom but not top.
        val tab = ShortsInsets.leftover(bars, ShortsInsets.Sides(left = 0, top = 0, right = 0, bottom = 48))
        assertEquals(80, tab.top)
        assertEquals(0, tab.bottom)
        // Normal tabs: root applies all sides, nothing left for children.
        val home = ShortsInsets.leftover(bars, bars)
        assertEquals(0, home.top)
        assertEquals(0, home.bottom)
        val insets = src("java/com/bear/ytclassic/Insets.kt")
        assertTrue(insets.contains("ShortsInsets.leftover"))
        assertFalse(insets.contains("WindowInsetsCompat.CONSUMED"))
        assertTrue(src("java/com/bear/ytclassic/ShortsController.kt").contains("ShortsInsets.statusStripHeight"))
        assertTrue(src("java/com/bear/ytclassic/ShortsActivity.kt").contains("show(WindowInsetsCompat.Type.statusBars())"))
        assertTrue(src("java/com/bear/ytclassic/ShortsActivity.kt").contains("show(WindowInsetsCompat.Type.navigationBars())"))
        assertFalse(src("java/com/bear/ytclassic/ShortsActivity.kt").contains("hideSystemBars"))
        assertFalse(src("java/com/bear/ytclassic/ShortsActivity.kt").contains("hide(WindowInsetsCompat.Type.navigationBars())"))
    }

    @Test fun avatarsAreCachedAndOpenTheChannel() {
        ShortsAvatars.clear()
        assertEquals(null, ShortsAvatars.get("https://v/a", "https://c/a"))
        ShortsAvatars.put("https://v/a", "https://c/a", "https://img/a.jpg")
        assertEquals("https://img/a.jpg", ShortsAvatars.get("https://v/a", null))
        assertEquals("https://img/a.jpg", ShortsAvatars.get(null, "https://c/a"))
        ShortsAvatars.put("https://v/a", "https://c/a", "")
        assertEquals("https://img/a.jpg", ShortsAvatars.get("https://v/a", "https://c/a"))
        ShortsAvatars.clear()
        val adapter = src("java/com/bear/ytclassic/ShortsPagerAdapter.kt")
        assertTrue(adapter.contains("openChannel"))
        assertTrue(adapter.contains("h.avatar.setOnClickListener"))
        assertTrue(adapter.contains("h.name.setOnClickListener"))
        // 6.0.30: owner (real uploader) resolves the cached avatar; resolve goes through UploaderAvatars
        assertTrue(adapter.contains("ShortsPlayback.owner(item)"))
        assertTrue(src("java/com/bear/ytclassic/ShortsPlayback.kt").contains("ShortsAvatars.get"))
        assertTrue(src("java/com/bear/ytclassic/ShortsPrepare.kt").contains("uploaderAvatars"))
        assertTrue(src("java/com/bear/ytclassic/ShortsAvatars.kt").contains("UploaderAvatars.resolve"))
        assertFalse(adapter.contains("setOnLongClickListener"))
    }

    @Test fun settingsGearOnlyOnYouTab() {
        val act = src("java/com/bear/ytclassic/MainActivity.kt")
        assertTrue(act.contains("R.id.nav_library"))
        assertTrue(act.contains("btnSettings"))
        assertTrue(act.contains("View.VISIBLE"))
        // Gear is hidden unless the คุณ tab is selected.
        // 6.3.6b: decided by TabChrome (behaviour tested in Features636bTest)
        assertTrue(act.contains("TabChrome(R.id.nav_shorts, R.id.nav_library)"))
        assertTrue(src("java/com/bear/ytclassic/TabChrome.kt").contains("gear = id == libraryId"))
        val xml = layout("activity_main.xml")
        assertTrue(xml.contains("btnSettings"))
        assertTrue(xml.contains("android:visibility=\"gone\""))
        assertFalse(ShortsLayoutRules.rootTag(layout("shorts_feed.xml")) == "include")
        val gradle = gradleText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
        assertFalse(gradle.contains("layoutRootCheck"))
    }
}
