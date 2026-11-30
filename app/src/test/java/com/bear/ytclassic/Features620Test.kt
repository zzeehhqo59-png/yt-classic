package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features620Test {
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

    @Test fun qualityUsesShorterSideForPortraitLandscapeAndSquare() {
        // Portrait 9:16 (NewPipe height is the long side).
        assertEquals(144, QualityLabel.pixels(144, 256))
        assertEquals(240, QualityLabel.pixels(240, 426))
        assertEquals(360, QualityLabel.pixels(360, 640))
        assertEquals(480, QualityLabel.pixels(480, 854))
        assertEquals(720, QualityLabel.pixels(720, 1280))
        // Landscape 16:9 (height is already the short side).
        assertEquals(144, QualityLabel.pixels(256, 144))
        assertEquals(480, QualityLabel.pixels(854, 480))
        assertEquals(720, QualityLabel.pixels(1280, 720))
        assertEquals(1080, QualityLabel.pixels(1920, 1080))
        // Square.
        assertEquals(720, QualityLabel.pixels(720, 720))
        assertEquals(1080, QualityLabel.pixels(1080, 1080))
        assertEquals("480p", QualityLabel.text(480, 854))
        assertEquals("480p", QualityLabel.text(854, 480))
        assertEquals("720p60", QualityLabel.text(1280, 720, fps = 60))
        assertEquals(0, QualityLabel.pixels(0, 0))
        assertEquals("", QualityLabel.text(0, 0))
    }

    @Test fun qualityChoicesDedupeAndUseLabelPixels() {
        // Same label twice (two streams that map to 720p) stays one row.
        val duped = ShortsClip.qualityChoices(listOf(360, 720, 720, 1080), autoIndex = 1, playingHeight = 720)
        assertEquals("อัตโนมัติ (720p)", duped.first().label)
        assertEquals(listOf("360p", "720p", "1080p"), duped.drop(1).map { it.label })
        assertEquals(1, duped.count { it.label == "720p" })

        // After StreamSources stores the shorter side, portrait rungs look like landscape.
        val portrait = listOf(144, 240, 360, 480, 720)
        val choices = ShortsClip.qualityChoices(portrait, autoIndex = 3, playingHeight = 480)
        assertEquals("อัตโนมัติ (480p)", choices.first().label)
        assertEquals(listOf("144p", "240p", "360p", "480p", "720p"), choices.drop(1).map { it.label })
        assertEquals(choices.drop(1).map { it.label }.distinct(), choices.drop(1).map { it.label })

        assertEquals("อัตโนมัติ (480p)", ShortsClip.qualityMenuLabel(false, 480))
        assertFalse(ShortsClip.qualityMenuLabel(false, 480).contains("854"))
        assertEquals("720p", ShortsClip.qualityMenuLabel(true, 720))
    }

    @Test fun sourcesAndThemesUseShorterSideAndRoundedChrome() {
        val sources = src("java/com/bear/ytclassic/StreamSources.kt")
        assertTrue(sources.contains("QualityLabel.pixels"))
        assertTrue(sources.contains("QualityLabel.text"))
        val playback = src("java/com/bear/ytclassic/ShortsPlayback.kt")
        assertTrue(playback.contains("QualityLabel.pixels"))
        val downloads = src("java/com/bear/ytclassic/Downloads.kt")
        assertTrue(downloads.contains("QualityLabel.pixels"))
        val themes = File(main, "res/values/themes.xml").readText()
        assertTrue(themes.contains("dialogCornerRadius"))
        assertTrue(themes.contains("Theme.YTClassic.Dialog"))
        assertTrue(themes.contains("bottomSheetDialogTheme"))
        assertTrue(themes.contains("popupMenuStyle"))
        assertTrue(themes.contains("Shape.YTClassic.Sheet"))
        assertTrue(File(main, "res/drawable/bg_dialog.xml").readText().contains("16dp"))
        assertTrue(File(main, "res/drawable/bg_popup.xml").readText().contains("16dp"))
        assertTrue(src("java/com/bear/ytclassic/ShortsMenu.kt").contains("roundContainer"))
        assertTrue(src("java/com/bear/ytclassic/ShortsComments.kt").contains("roundContainer"))
        assertTrue(src("java/com/bear/ytclassic/Comments.kt").contains("roundContainer"))
        val gradle = gradleText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
    }
}
