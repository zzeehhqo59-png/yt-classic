package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.random.Random

class Features623Test {
    private fun v(id: String) = VideoItem(
        url = "https://www.youtube.com/watch?v=$id", title = id, channel = "c", channelUrl = null, thumb = null, avatar = null,
        durationSec = 60, views = 1, age = "", live = false, upcoming = false, members = false, scheduledEpochMs = 0,
    )
    private fun row(id: Long, url: String, audio: Boolean = false, height: Int = 720, status: Int, total: Long) =
        DlLogic.Row(id, "https://www.youtube.com/watch?v=$url", audio, height, status, total)

    @Before fun reset() { PlayQueue.clear(); PlayQueue.rng = Random.Default }

    @Test fun completenessRejectsEmptyTinyOrFarBelowExpected() {
        assertFalse(DlLogic.isComplete(0, 1_000_000))
        assertFalse(DlLogic.isComplete(1, 1_000_000))
        assertFalse(DlLogic.isComplete(DlLogic.MIN_DONE_BYTES - 1, 0))
        assertTrue(DlLogic.isComplete(DlLogic.MIN_DONE_BYTES, 0))
        assertFalse(DlLogic.isComplete(50_000, 1_142_654))
        assertTrue(DlLogic.isComplete(1_144_740, 1_142_654))
        assertTrue(DlLogic.shouldCopyPart(4_000, 1_142_654, 1_142_654))
        assertFalse(DlLogic.shouldCopyPart(1_144_740, 1_142_654, 1_142_654))
    }

    @Test fun audioOnlySkipsMux() {
        assertTrue(DlLogic.skipMux(true))
        assertFalse(DlLogic.skipMux(false))
    }

    @Test fun fabHiddenWhenEmptyOrOnlyCurrentAfterClear() {
        assertFalse(DlLogic.shouldShowFab(0, null))
        assertTrue(DlLogic.shouldShowFab(2, null))
        assertTrue(DlLogic.shouldShowFab(0, "เพลย์ลิสต์"))
        PlayQueue.start(listOf(v("a"), v("b"), v("c")), 0, "เพลย์")
        assertTrue(PlayQueue.shouldShowFab())
        PlayQueue.clearUpcoming()
        assertEquals(listOf("a"), PlayQueue.items().map { it.title })
        assertEquals(1, PlayQueue.size)
        assertFalse(PlayQueue.shouldShowFab())
        PlayQueue.clear()
        assertFalse(PlayQueue.shouldShowFab())
    }

    @Test fun playlistSessionShowsFabEvenOnLastItem() {
        PlayQueue.start(listOf(v("a"), v("b")), 1, "ซีซัน")
        assertEquals("b", PlayQueue.current?.title)
        assertTrue(PlayQueue.shouldShowFab())
    }

    @Test fun dupDetectionDoneBusyAndFailed() {
        val done = listOf(row(1, "x", status = 3, total = 1_000_000))
        assertEquals(DlLogic.Dup.Done, DlLogic.dup(done[0].url, false, 720, done).kind)
        val tiny = listOf(row(1, "x", status = 3, total = 4000))
        assertEquals(DlLogic.Dup.FailedSame, DlLogic.dup(tiny[0].url, false, 720, tiny).kind)
        val busy = listOf(row(2, "x", status = 1, total = 100))
        assertEquals(DlLogic.Dup.Busy, DlLogic.dup(busy[0].url, false, 720, busy).kind)
        val otherQuality = listOf(row(3, "x", status = 3, total = 1_000_000))
        assertEquals(DlLogic.Dup.None, DlLogic.dup(otherQuality[0].url, true, 0, otherQuality).kind)
        assertTrue(DlLogic.needsRedownload(4, 4000, "ไฟล์ไม่สมบูรณ์"))
        assertFalse(DlLogic.needsRedownload(4, 1_000_000, "การเชื่อมต่อขัดข้อง"))
        assertTrue(DlLogic.isTinyDone(3, 100))
    }

    @Test fun failMessageDoesNotMapEveryIoToConnection() {
        assertEquals("การเชื่อมต่อขัดข้อง", DlLogic.failMessage(UnknownHostException("x")))
        assertEquals("การเชื่อมต่อขัดข้อง", DlLogic.failMessage(SocketTimeoutException("t")))
        assertEquals("ไม่พบขนาดไฟล์", DlLogic.failMessage(java.io.IOException("no length")))
        assertEquals("ไฟล์ไม่สมบูรณ์", DlLogic.failMessage(IllegalStateException("ไฟล์ไม่สมบูรณ์")))
        assertEquals("ดาวน์โหลดไม่สำเร็จ", DlLogic.failMessage(java.io.IOException("EPIPE broken")))
        assertEquals("ดาวน์โหลดไม่ได้ วิดีโอนี้เฉพาะสมาชิกช่อง", DlLogic.gateReason(0, false, false, true, false))
        assertEquals("ดาวน์โหลดไม่ได้ วิดีโอนี้ต้องซื้อ", DlLogic.gateReason(0, false, false, false, true))
        assertEquals("ดาวน์โหลดไม่ได้ วิดีโอนี้ยังไม่เผยแพร่", DlLogic.gateReason(0, false, true, false, false))
        assertEquals("วิดีโอนี้มีแต่สตรีมแบบ DASH/HLS ยังดาวน์โหลดไม่ได้", DlLogic.emptyOptionsMessage(false, true))
        assertEquals("วิดีโอนี้ดาวน์โหลดไม่ได้", DlLogic.emptyOptionsMessage(false, false))
    }

    @Test fun stringsAndVersion() {
        val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
        fun src(path: String) = File(main, path).readText()
        val dl = src("java/com/bear/ytclassic/Downloads.kt")
        assertTrue(dl.contains("skipMux(audioOnly)"))
        assertTrue(dl.contains("samples == 0"))
        assertTrue(dl.contains("ไฟล์ไม่สมบูรณ์"))
        assertTrue(dl.contains("เล่นไฟล์ที่ดาวน์โหลดแล้ว"))
        assertTrue(dl.contains("กำลังดาวน์โหลดอยู่"))
        val svc = src("java/com/bear/ytclassic/DownloadService.kt")
        assertTrue(svc.contains("CH_DONE"))
        assertTrue(svc.contains("IMPORTANCE_HIGH"))
        assertTrue(svc.contains("playDownloadId"))
        assertTrue(svc.contains("DlLogic.failMessage"))
        assertTrue(src("java/com/bear/ytclassic/ShortsMenu.kt").contains("menuDownload"))
        assertTrue(src("res/layout/item_watch_header.xml").contains("btnDownload"))
        assertTrue(src("java/com/bear/ytclassic/WatchQueueUi.kt").contains("shouldShowFab()"))
        val gradle = listOf(File(main.parentFile, "build.gradle.kts"), File(main.parentFile.parentFile, "build.gradle.kts")).first { it.exists() }.readText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
    }
}
