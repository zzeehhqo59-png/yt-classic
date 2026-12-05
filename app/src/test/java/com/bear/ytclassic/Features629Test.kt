package com.bear.ytclassic

import com.google.android.exoplayer2.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneId

class Features629Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun kt(name: String) = File(main, "java/com/bear/ytclassic/$name").readText()
    private val bkk = ZoneId.of("Asia/Bangkok")

    @Test fun versionIs629() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        // 6.0.30+: later releases bump the version
        val code = Regex("versionCode = (\\d+)").find(g)!!.groupValues[1].toInt()
        assertTrue(code >= 7029)
    }

    // ---- 1: Shorts load error survives later UI syncs ----
    @Test fun shortsLoadErrorWinsAndSpinnerOnlyWhileLoading() {
        assertEquals("net", ShortsLogic.uiError(loadingNow = false, loadError = "net", playerError = true))
        assertEquals(ShortsLogic.PLAYER_ERROR, ShortsLogic.uiError(false, null, true))
        assertNull(ShortsLogic.uiError(false, null, false))
        assertNull(ShortsLogic.uiError(true, "net", true))
        val pb = kt("ShortsPlayback.kt")
        assertTrue(pb.contains("loadError = item.url to msg"))
        assertTrue(pb.contains("ShortsLogic.uiError(loadingNow, failed"))
    }

    // ---- 2 + 3 + 8: autoplay / replay after the end ----
    @Test fun autoplayCancelledWhenPlayerLeavesEnded() {
        assertTrue(Autoplay.shouldCancel(Player.STATE_BUFFERING, hasOffer = true))
        assertTrue(Autoplay.shouldCancel(Player.STATE_READY, hasOffer = true))
        assertTrue(Autoplay.shouldCancel(Player.STATE_IDLE, hasOffer = true))
        assertFalse(Autoplay.shouldCancel(Player.STATE_ENDED, hasOffer = true))
        assertFalse(Autoplay.shouldCancel(Player.STATE_READY, hasOffer = false))
        assertTrue(kt("Playback.kt").contains("Autoplay.shouldCancel(s, _autoplay.value != null)"))
    }

    @Test fun miniBarAndListTapReplayAnEndedVideo() {
        assertTrue(kt("MiniPlayerBar.kt").contains("Playback.replayIfEnded()"))
        assertTrue(PlaybackNav.replayOnReopen(reuse = true, explicitItem = true, expandFrom = -1f))
        assertFalse(PlaybackNav.replayOnReopen(reuse = true, explicitItem = true, expandFrom = 1f)) // mini bar expand
        assertFalse(PlaybackNav.replayOnReopen(reuse = true, explicitItem = false, expandFrom = -1f)) // notification
        assertFalse(PlaybackNav.replayOnReopen(reuse = false, explicitItem = true, expandFrom = -1f))
        assertTrue(kt("WatchLayer.kt").contains("PlaybackNav.replayOnReopen("))
    }

    // ---- 4 + 9: Shorts players freed, prewarm only for the feed ----
    @Test fun shortsReleaseAndWarmRules() {
        assertTrue(ShortsLogic.IDLE_RELEASE_MS >= 30_000L)
        assertTrue(kt("ShortsPlayback.kt").contains("if (!active.value) release()"))
        assertTrue(ShortsLogic.shouldWarm(sessionPending = false, loadStarted = false, showingSession = false))
        assertTrue(ShortsLogic.shouldWarm(false, loadStarted = true, showingSession = true))
        assertFalse(ShortsLogic.shouldWarm(false, loadStarted = true, showingSession = false))
        assertFalse(ShortsLogic.shouldWarm(sessionPending = true, loadStarted = false, showingSession = false))
    }

    // ---- 5 + 6 + 7: playback service ----
    @Test fun serviceForegroundAndRestartRules() {
        assertTrue(MediaEnded.keepForeground(hasItem = true, ongoing = true, sdk = 30))
        assertFalse(MediaEnded.keepForeground(hasItem = true, ongoing = false, sdk = 33))
        assertTrue(MediaEnded.keepForeground(hasItem = true, ongoing = false, sdk = 34))
        assertFalse(MediaEnded.keepForeground(hasItem = false, ongoing = false, sdk = 36))
        assertTrue(MediaEnded.stopOnRestart(intentNull = true, hasItem = false))
        assertFalse(MediaEnded.stopOnRestart(intentNull = true, hasItem = true))
        assertFalse(MediaEnded.stopOnRestart(intentNull = false, hasItem = false))
        assertTrue(kt("PlaybackService.kt").contains("return START_NOT_STICKY"))
        assertFalse(kt("PlaybackService.kt").contains("START_STICKY\n"))
    }

    @Test fun headsetResumeOnlyWithinAnHour() {
        val now = 10_000_000L
        assertTrue(MediaEnded.isRecent(now - 5 * 60_000L, now))
        assertTrue(MediaEnded.isRecent(now - MediaEnded.RESUME_WINDOW_MS, now))
        assertFalse(MediaEnded.isRecent(now - MediaEnded.RESUME_WINDOW_MS - 1, now))
        assertFalse(MediaEnded.isRecent(0L, now))
        assertFalse(MediaEnded.isRecent(now + 1000, now))
        assertTrue(kt("PlaybackService.kt").contains("MediaEnded.isRecent(Prefs.lastPlayedAt"))
    }

    // ---- 10: dataSync timeout ----
    @Test fun downloadServiceHandlesFgsTimeout() {
        val s = kt("DownloadService.kt")
        assertTrue(s.contains("override fun onTimeout(startId: Int, fgsType: Int)"))
        assertTrue(s.contains("timedOut = true"))
        assertTrue(s.contains("if (!goForeground(next.title))"))
    }

    // ---- บันทึกปัญหา ----
    @Test fun problemLogEncodeDecodeRoundTrip() {
        val e = ProblemLogFormat.Entry(1_700_000_000_000, ProblemLogFormat.KIND_CRASH, "a\tb\nline2 \\n literal")
        val line = ProblemLogFormat.encode(e)
        assertFalse(line.contains('\n'))
        assertEquals(e, ProblemLogFormat.decode(line))
        assertNull(ProblemLogFormat.decode("garbage"))
        assertNull(ProblemLogFormat.decode("x\tload\tmsg"))
    }

    @Test fun problemLogMessagesAreCapped() {
        val long = "x".repeat(ProblemLogFormat.MAX_MESSAGE + 500)
        val d = ProblemLogFormat.decode(ProblemLogFormat.encode(ProblemLogFormat.Entry(1, ProblemLogFormat.KIND_LOAD, long)))!!
        assertTrue(d.message.length <= ProblemLogFormat.MAX_MESSAGE + 2)
        val crash = "y".repeat(ProblemLogFormat.MAX_MESSAGE + 500)
        assertEquals(crash, ProblemLogFormat.limit(ProblemLogFormat.KIND_CRASH, crash))
    }

    @Test fun problemLogStoreKeepsNewest200AndClears() {
        val dir = Files.createTempDirectory("plog").toFile()
        try {
            val store = ProblemLogStore(File(dir, "p.txt"))
            for (i in 1..260) store.add(ProblemLogFormat.Entry(i.toLong(), ProblemLogFormat.KIND_LOAD, "m$i"))
            val list = store.entries()
            assertEquals(ProblemLogFormat.CAP, list.size)
            assertEquals("m260", list.first().message) // newest first
            assertEquals("m61", list.last().message)
            assertTrue(File(dir, "p.txt").readLines().size <= ProblemLogFormat.CAP + ProblemLogFormat.CAP / 4)
            store.clear()
            assertTrue(store.entries().isEmpty())
            store.add(ProblemLogFormat.Entry(5, ProblemLogFormat.KIND_PLAY, "after clear"))
            assertEquals(listOf("after clear"), store.entries().map { it.message })
        } finally { dir.deleteRecursively() }
    }

    @Test fun problemLogCopyTextHasDeviceHeaderAndEntries() {
        val entries = listOf(
            ProblemLogFormat.Entry(1_764_820_800_000, ProblemLogFormat.KIND_PLAY, "เล่นวิดีโอ"),
            ProblemLogFormat.Entry(1_764_817_200_000, ProblemLogFormat.KIND_CRASH, "boom"),
        )
        val t = ProblemLogFormat.copyText(entries, "6.0.29 (7029)", "16", 36, "Samsung SM-S928B", bkk)
        assertTrue(t.contains("แอป: 6.0.29 (7029)"))
        assertTrue(t.contains("Android: 16 (API 36)"))
        assertTrue(t.contains("เครื่อง: Samsung SM-S928B"))
        assertTrue(t.contains("จำนวน: 2 รายการ"))
        assertTrue(t.contains("[04/12/2025 11:00:00] เล่นไม่สำเร็จ"))
        assertTrue(t.contains("แอปหยุดทำงาน (แครช) · รุ่นเก่า\nboom"))
        assertTrue(t.indexOf("เล่นวิดีโอ") < t.indexOf("boom"))
    }

    @Test fun problemLogDescribeIncludesCauseChain() {
        val e = RuntimeException("outer", java.io.IOException("socket closed"))
        val d = ProblemLogFormat.describe("เปิดวิดีโอ", e, "https://youtu.be/x")
        assertTrue(d.startsWith("เปิดวิดีโอ\nhttps://youtu.be/x\njava.lang.RuntimeException: outer"))
        assertTrue(d.contains("สาเหตุ: java.io.IOException: socket closed"))
        assertTrue(d.contains("  at "))
        assertEquals("ที่ไหน", ProblemLogFormat.describe("ที่ไหน", null))
        assertTrue(ProblemLogFormat.needsRotate(251))
        assertFalse(ProblemLogFormat.needsRotate(250))
    }

    @Test fun problemLogScreenIsWiredWithVisibleButtonsAndNoLongPress() {
        val layout = File(main, "res/layout/activity_problem_log.xml").readText()
        assertTrue(layout.contains("android:text=\"คัดลอกอันใหม่\""))
        assertTrue(layout.contains("android:text=\"คัดลอกทั้งหมด\""))
        assertTrue(layout.contains("android:text=\"ล้าง\""))
        assertTrue(layout.contains("android:maxLines=\"2\""))
        assertTrue(layout.contains("android:minWidth=\"0dp\""))
        val act = kt("ProblemLogActivity.kt") + kt("ProblemLogAdapter.kt")
        assertFalse(act.contains("LongClick"))
        assertTrue(act.contains("setNegativeButton(\"ยกเลิก\""))
        assertTrue(kt("SettingsPages.kt").contains("ProblemLogActivity::class.java"))
        assertTrue(File(main, "AndroidManifest.xml").readText().contains(".ProblemLogActivity"))
        assertTrue(kt("App.kt").contains("ProblemLog.init(this)"))
        // local only: no network client in the log code
        val logCode = kt("ProblemLog.kt") + kt("ProblemLogStore.kt") + kt("ProblemLogFormat.kt")
        assertFalse(logCode.contains("okhttp") || logCode.contains("HttpURLConnection") || logCode.contains("DownloaderImpl"))
    }
}
