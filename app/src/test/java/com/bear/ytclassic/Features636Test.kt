package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId

class Features636Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun kt(name: String) = File(main, "java/com/bear/ytclassic/$name").readText()
    private fun lay(name: String) = File(main, "res/layout/$name").readText()
    private val cur = "6.3.6"
    private fun e(t: Long, msg: String, ver: String = cur, kind: String = ProblemLogFormat.KIND_INFO) =
        ProblemLogFormat.Entry(t, kind, msg, ver)

    @Test fun selectNewFiltersByTimeAndCurrentVersion() {
        val list = listOf(
            e(300, "new-cur"),
            e(250, "new-oldver", "6.3.5"),
            e(200, "copied-cur"),
            e(150, "legacy", ""),
        )
        val fresh = ProblemLogFormat.selectNew(list, lastCopiedMs = 200, currentVersion = cur)
        assertEquals(listOf("new-cur"), fresh.map { it.message })
    }

    @Test fun legacyAndOlderVersionsAreNeverNew() {
        val last = 0L
        assertFalse(ProblemLogFormat.isNew(e(9_000, "legacy", ""), last, cur))
        assertFalse(ProblemLogFormat.isNew(e(9_000, "old", "6.3.5"), last, cur))
        assertFalse(ProblemLogFormat.isNew(e(9_000, "blank-cur", " "), last, cur))
        assertTrue(ProblemLogFormat.isNew(e(9_000, "ok"), last, cur))
        assertFalse("equal to lastCopied is not newer", ProblemLogFormat.isNew(e(100, "eq"), 100, cur))
    }

    @Test fun emptyNewCopySelectsNothing() {
        assertTrue(ProblemLogFormat.selectNew(emptyList(), 0, cur).isEmpty())
        assertTrue(ProblemLogFormat.selectNew(listOf(e(1, "old", "6.3.5"), e(2, "leg", "")), 0, cur).isEmpty())
        assertTrue(ProblemLogFormat.selectNew(listOf(e(10, "already")), lastCopiedMs = 10, currentVersion = cur).isEmpty())
    }

    @Test fun dividerSitsBetweenNewAndAlreadyCopied() {
        val list = listOf(e(300, "a"), e(250, "b", "6.3.5"), e(200, "c"), e(100, "d", ""))
        val rows = ProblemLogFormat.rows(list, lastCopiedMs = 200, currentVersion = cur)
        assertEquals(5, rows.size)
        assertEquals(1, ProblemLogFormat.dividerAt(rows))
        val fresh = rows.filterIsInstance<ProblemLogFormat.Row.Item>().filter { !it.dimmed }
        val dimmed = rows.filterIsInstance<ProblemLogFormat.Row.Item>().filter { it.dimmed }
        assertEquals(listOf("a"), fresh.map { it.entry.message })
        assertEquals(listOf("b", "c", "d"), dimmed.map { it.entry.message })
        assertEquals("6.3.6", fresh[0].versionLabel)
        assertEquals(listOf("รุ่นเก่า", "6.3.6", "รุ่นเก่า"), dimmed.map { it.versionLabel })
        assertTrue(rows[1] is ProblemLogFormat.Row.Divider)
    }

    @Test fun noDividerWhenAllNewOrAllOld() {
        assertEquals(-1, ProblemLogFormat.dividerAt(ProblemLogFormat.rows(listOf(e(3, "a"), e(2, "b")), 0, cur)))
        assertEquals(-1, ProblemLogFormat.dividerAt(ProblemLogFormat.rows(listOf(e(3, "a", ""), e(2, "b", "6.3.5")), 0, cur)))
        assertEquals(-1, ProblemLogFormat.dividerAt(ProblemLogFormat.rows(emptyList(), 0, cur)))
    }

    @Test fun versionTagAndLegacyDecode() {
        assertEquals("6.3.6", ProblemLogFormat.versionTag(e(1, "x"), cur))
        assertEquals("รุ่นเก่า", ProblemLogFormat.versionTag(e(1, "x", ""), cur))
        assertEquals("รุ่นเก่า", ProblemLogFormat.versionTag(e(1, "x", "6.3.5"), cur))
        val old = ProblemLogFormat.decode("1700000000000\tinfo\thello")!!
        assertEquals("", old.version)
        assertEquals("hello", old.message)
        val round = ProblemLogFormat.decode(ProblemLogFormat.encode(e(7, "hi\tthere", "6.3.6")))!!
        assertEquals("6.3.6", round.version)
        assertEquals("hi\tthere", round.message)
    }

    @Test fun copyTextHeaderCountIsCopiedSizeAndEachLineHasVersion() {
        val entries = listOf(e(1_764_820_800_000, "ใหม่", "6.3.6", ProblemLogFormat.KIND_PLAY), e(1_764_817_200_000, "เก่า", "", ProblemLogFormat.KIND_CRASH))
        val t = ProblemLogFormat.copyText(entries, "6.3.6 (7036)", "16", 36, "Infinix X6873", ZoneId.of("Asia/Bangkok"))
        assertTrue(t.contains("แอป: 6.3.6 (7036)"))
        assertTrue(t.contains("จำนวน: 2 รายการ"))
        assertTrue(t.contains("เล่นไม่สำเร็จ · 6.3.6"))
        assertTrue(t.contains("แอปหยุดทำงาน (แครช) · รุ่นเก่า"))
        assertTrue(t.indexOf("ใหม่") < t.indexOf("เก่า"))
        val onlyNew = ProblemLogFormat.copyText(listOf(entries[0]), "6.3.6 (7036)", "16", 36, "Infinix X6873", ZoneId.of("Asia/Bangkok"))
        assertTrue(onlyNew.contains("จำนวน: 1 รายการ"))
        assertFalse(onlyNew.contains("รุ่นเก่า"))
    }

    @Test fun wiringButtonsFitAndNoLongPress() {
        val layout = lay("activity_problem_log.xml")
        assertTrue(layout.contains("android:text=\"คัดลอกอันใหม่\""))
        assertTrue(layout.contains("@+id/btnCopyAll"))
        assertTrue(layout.contains("android:text=\"คัดลอกทั้งหมด\""))
        assertTrue(layout.contains("android:text=\"ล้าง\""))
        assertTrue(layout.contains("android:minWidth=\"0dp\""))
        assertTrue(layout.contains("android:maxLines=\"2\""))
        assertTrue(lay("item_problem.xml").contains("@+id/problem_version"))
        assertTrue(lay("item_problem_divider.xml").contains("คัดลอกไปแล้ว"))
        val act = kt("ProblemLogActivity.kt") + kt("ProblemLogAdapter.kt")
        assertFalse(act.contains("LongClick") || act.contains("setOnLongClickListener"))
        assertTrue(act.contains("ยังไม่มีปัญหาใหม่"))
        assertTrue(act.contains("ProblemLog.markCopied()"))
        assertTrue(kt("ProblemLog.kt").contains("appVersion"))
        assertTrue(kt("ProblemLogAdapter.kt").contains("0.45f"))
    }

    @Test fun versionIs636() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        val code = Regex("versionCode = (\\d+)").find(g)!!.groupValues[1].toInt()
        assertTrue(code >= 7036)
    }
}
