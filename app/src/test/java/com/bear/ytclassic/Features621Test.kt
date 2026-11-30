package com.bear.ytclassic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features621Test {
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

    @Test fun listIdsAreUniquePerLayoutAndSettingsIsNotRecycler() {
        val layouts = File(main, "res/layout").listFiles().orEmpty().filter { it.extension == "xml" }
        val hits = layouts.filter { it.readText().contains("""android:id="@+id/list"""") }.map { it.name }
        assertTrue("shared @+id/list must be gone, still in $hits", hits.isEmpty())
        val settings = src("res/layout/activity_settings.xml")
        assertTrue(settings.contains("@+id/settings_list"))
        assertTrue(settings.contains("<LinearLayout"))
        assertFalse(settings.contains("RecyclerView android:id=\"@+id/settings_list\""))
        assertTrue(src("res/layout/activity_channel_about.xml").contains("@+id/about_list"))
        assertTrue(src("res/layout/fragment_list.xml").contains("@+id/feed_list"))
        assertTrue(src("res/layout/activity_watch.xml").contains("@+id/watch_list"))
        assertTrue(src("res/layout/activity_list.xml").contains("@+id/video_list"))
        assertTrue(src("res/layout/activity_series.xml").contains("@+id/series_list"))
        assertTrue(src("java/com/bear/ytclassic/SettingsActivity.kt").contains("R.id.settings_list"))
        assertTrue(src("java/com/bear/ytclassic/WatchLayer.kt").contains("R.id.watch_list"))
    }

    @Test fun popupMenusUseAppCompatAndThemeStyle() {
        val files = listOf("VideoMenu.kt", "LibraryDownloads.kt", "VideoListActivity.kt", "Comments.kt")
        for (name in files) {
            val t = src("java/com/bear/ytclassic/$name")
            assertTrue("$name must import AppCompat PopupMenu", t.contains("import androidx.appcompat.widget.PopupMenu"))
            assertFalse("$name must not use framework PopupMenu", t.contains("import android.widget.PopupMenu"))
        }
        val themes = src("res/values/themes.xml")
        assertTrue(themes.contains("<item name=\"popupMenuStyle\">"))
        assertTrue(themes.contains("<item name=\"android:popupMenuStyle\">"))
        assertTrue(themes.contains("Widget.YTClassic.PopupMenu"))
        val gradle = gradleText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
    }
}
