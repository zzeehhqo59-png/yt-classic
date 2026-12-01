package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

class Features624Test {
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

    private fun clip(id: String, title: String = id, channel: String = "ch") = VideoItem(
        url = "https://www.youtube.com/shorts/$id",
        title = title, channel = channel, channelUrl = "https://www.youtube.com/channel/$channel",
        thumb = null, avatar = null, durationSec = 12, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0,
        shortForm = true,
    )

    @Test fun versionIsPinnedInGradle() {
        val gradle = gradleText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
    }

    @Test fun youHeaderDropsWatchedCount() {
        assertEquals("ติดตาม 5 ช่อง", LibraryModel.profileLine(
            LibraryModel.Snapshot(subscriptions = 5, watchedCount = 99),
        ))
        assertFalse(src("java/com/bear/ytclassic/LibraryModel.kt").contains("ดูแล้ว"))
    }

    @Test fun discoverSeedsPreferCurrentFinishedLikedThenWatched() {
        val cur = listOf(clip("cur1"))
        val finished = listOf(clip("fin1"), clip("fin2"))
        val liked = listOf(clip("like1"))
        val watched = listOf(clip("cur1"), clip("watch1"), clip("fin1"))
        val seeds = ShortsDiscover.seedUrls(cur, finished, liked, watched)
        assertEquals(listOf(
            "https://www.youtube.com/shorts/cur1",
            "https://www.youtube.com/shorts/fin1",
            "https://www.youtube.com/shorts/fin2",
            "https://www.youtube.com/shorts/like1",
            "https://www.youtube.com/shorts/watch1",
        ), seeds)
        assertTrue(seeds.size <= ShortsDiscover.SEED_CAP)
    }

    @Test fun discoverSubsStayAMinorityAndSkipSeenHidden() {
        assertEquals(1, ShortsDiscover.subQuota(8))
        assertEquals(0, ShortsDiscover.subQuota(4))
        assertTrue(ShortsDiscover.subQuota(20) <= 3)
        val related = (1..6).map { clip("r$it", channel = "rel") }
        val fill = (1..6).map { clip("f$it", channel = "fill") }
        val subs = (1..8).map { clip("s$it", channel = "sub") }
        val seen = setOf(related[0].url)
        val hiddenV = setOf(fill[0].url)
        val hiddenCh = setOf(Recommender.channelKey(subs[0]))
        val page = ShortsDiscover.compose(related, fill, subs, seen, hiddenV, hiddenCh, Random(1))
        assertFalse(page.any { it.url == related[0].url })
        assertFalse(page.any { it.url == fill[0].url })
        assertFalse(page.any { it.url == subs[0].url })
        val subCount = page.count { it.channel == "sub" }
        assertTrue("sub share $subCount in ${page.size}", subCount <= ShortsDiscover.subQuota(ShortsDiscover.PAGE))
        assertTrue(page.size <= ShortsDiscover.PAGE)
        assertEquals(page.size, page.map { it.url }.toSet().size)
    }

    @Test fun captionStyleMapsToExoPlayerEdgeTypes() {
        val opaque = Captions.styleSpec(Captions.BG_OPAQUE)
        assertEquals(0xFF000000.toInt(), opaque.background)
        assertEquals(Captions.EDGE_NONE, opaque.edgeType)
        val semi = Captions.styleSpec(Captions.BG_SEMI)
        assertEquals(0x99000000.toInt(), semi.background)
        assertEquals(Captions.EDGE_NONE, semi.edgeType)
        val clear = Captions.styleSpec(Captions.BG_TRANSPARENT)
        assertEquals(0, clear.background)
        assertEquals(Captions.EDGE_OUTLINE, clear.edgeType)
        assertEquals(0xFF000000.toInt(), clear.edgeColor)
        assertEquals(0.08f, Captions.bottomPad(Captions.POS_BOTTOM))
        assertEquals(0.08f, Captions.bottomPad(Captions.POS_CENTER))
        assertEquals(0.08f, Captions.bottomPad(Captions.POS_LEFT))
        assertEquals(0f, Captions.leftPadFraction(Captions.POS_BOTTOM))
        assertEquals(0f, Captions.leftPadFraction(Captions.POS_RIGHT))
        assertEquals(14f, Captions.fontSp(Captions.SIZE_SMALL))
        assertEquals(20f, Captions.fontSp(Captions.SIZE_NORMAL))
        assertEquals(28f, Captions.fontSp(Captions.SIZE_LARGE))
    }

    @Test fun playerSheetDropsCaptionSizeAndSettingsKeepEveryRow() {
        val controls = src("java/com/bear/ytclassic/WatchControls.kt")
        assertFalse(controls.contains("ขนาดคำบรรยาย"))
        assertFalse(controls.contains("fontSheet"))
        assertTrue(controls.contains("คำบรรยาย"))
        val watch = src("res/layout/activity_watch.xml")
        assertFalse(watch.contains("landComments"))
        assertFalse(watch.contains("วิดีโอเพิ่มเติม"))
        assertFalse(watch.contains("landNext"))
        assertTrue(watch.contains("landLike"))
        assertTrue(watch.contains("android:gravity=\"end|center_vertical\""))
        val pages = src("java/com/bear/ytclassic/SettingsPages.kt") + src("java/com/bear/ytclassic/SettingsCaptions.kt") + src("java/com/bear/ytclassic/SettingsActivity.kt")
        val required = listOf(
            "โหมดมืด", "แสดงแท็บ Shorts", "จอลอย", "เล่นในเบื้องหลัง",
            "ปัดขึ้น/ลงเพื่อสลับเต็มจอ", "คุณภาพเริ่มต้นเมื่อใช้ Wi-Fi", "คุณภาพเริ่มต้นเมื่อใช้เน็ตมือถือ",
            "แสดงคำบรรยาย", "ภาษาคำบรรยาย", "ขนาดตัวอักษร", "พื้นหลังคำบรรยาย", "ตำแหน่งคำบรรยาย",
            "ภาษาเสียงที่ชอบ", "คุณภาพการดาวน์โหลดเริ่มต้น", "ดาวน์โหลดเฉพาะเสียง", "ถามคุณภาพทุกครั้ง",
            "บันทึกลงเครื่อง", "ตำแหน่งที่บันทึก", "หยุดประวัติการดูชั่วคราว", "ล้างประวัติการดู",
            "ล้างประวัติการค้นหา", "ซ่อนวิดีโอที่ดูไม่ได้", "ล้างรายการที่ซ่อนไว้",
            "นำเข้าการติดตาม", "ส่งออกการติดตาม", "เวอร์ชัน", "แหล่งข้อมูล",
        )
        for (label in required) assertTrue("missing setting $label", pages.contains(label))
        assertFalse(pages.contains("Premium"))
        assertFalse(pages.contains("YouTube Premium"))
        assertTrue(src("java/com/bear/ytclassic/SettingsActivity.kt").contains("R.id.settings_list"))
        assertTrue(src("res/layout/activity_settings.xml").contains("@+id/settings_list"))
        assertTrue(src("java/com/bear/ytclassic/SettingsCaptions.kt").contains("SubtitleView"))
        assertTrue(src("java/com/bear/ytclassic/CaptionsApply.kt").contains("CaptionStyleCompat"))
        assertTrue(src("java/com/bear/ytclassic/WatchTracks.kt").contains("CaptionsApply.applyTo"))
        assertTrue(src("java/com/bear/ytclassic/ShortsPlayback.kt").contains("CaptionsApply.applyTo"))
        assertTrue(src("java/com/bear/ytclassic/ShortsActivity.kt").contains("fromSession = true"))
    }
}
