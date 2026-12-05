package com.bear.ytclassic

import android.view.KeyEvent
import com.google.android.exoplayer2.Player
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features628Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()
    private fun kt(name: String) = src("java/com/bear/ytclassic/$name")
    private fun gradleText(): String {
        val dir = main.parentFile ?: return ""
        val a = File(dir, "build.gradle.kts")
        val b = File(dir.parentFile, "build.gradle.kts")
        return if (a.exists()) a.readText() else if (b.exists()) b.readText() else ""
    }

    private fun clip(id: String, chUrl: String? = null, ch: String = "", members: Boolean = false, live: Boolean = false) = VideoItem(
        url = "https://www.youtube.com/shorts/$id", title = id, channel = ch, channelUrl = chUrl,
        thumb = "t", avatar = null, durationSec = 15, views = 1, age = "",
        live = live, upcoming = false, members = members, scheduledEpochMs = 0, shortForm = true,
    )

    private fun keys(list: List<VideoItem>) = list.map { it.title.take(1) }

    @Test fun versionIs628OrLater() {
        val g = gradleText()
        val code = Regex("versionCode = (\\d+)").find(g)?.groupValues?.get(1)?.toInt() ?: 0
        assertTrue(code >= 7028)
    }

    // ---- A) media buttons after the video ended ----

    @Test fun endedIsReportedAsPausedNotStopped() {
        assertEquals(Player.STATE_READY, MediaEnded.reportState(Player.STATE_ENDED))
        assertEquals(Player.STATE_BUFFERING, MediaEnded.reportState(Player.STATE_BUFFERING))
        assertEquals(Player.STATE_IDLE, MediaEnded.reportState(Player.STATE_IDLE))
        assertFalse(MediaEnded.reportPlayWhenReady(Player.STATE_ENDED, true))
        assertTrue(MediaEnded.reportPlayWhenReady(Player.STATE_READY, true))
        assertFalse(MediaEnded.reportPlayWhenReady(Player.STATE_READY, false))
    }

    @Test fun serviceStaysForegroundWhileAVideoIsLoaded() {
        // 6.0.29: paused / ended stays foreground only on Android 14+ (13 and lower: swipeable)
        assertTrue(MediaEnded.keepForeground(hasItem = true, ongoing = false, sdk = 34))
        assertTrue(MediaEnded.keepForeground(hasItem = true, ongoing = true, sdk = 33))
        assertFalse(MediaEnded.keepForeground(hasItem = false, ongoing = false, sdk = 34)) // closed
    }

    @Test fun resumeKeysAfterProcessDeath() {
        assertTrue(MediaEnded.isResumeKey(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN))
        assertTrue(MediaEnded.isResumeKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.ACTION_DOWN))
        assertTrue(MediaEnded.isResumeKey(KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.ACTION_DOWN))
        assertFalse(MediaEnded.isResumeKey(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_UP))
        assertFalse(MediaEnded.isResumeKey(KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.ACTION_DOWN))
        assertFalse(MediaEnded.isResumeKey(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_DOWN))
    }

    @Test fun lastItemSkipsShortsAndLive() {
        val video = clip("aaaaaaaaaaa").copy(url = "https://www.youtube.com/watch?v=aaaaaaaaaaa", shortForm = false)
        val short = clip("bbbbbbbbbbb")
        val live = video.copy(url = "https://www.youtube.com/watch?v=ccccccccccc", live = true)
        assertEquals(video, MediaEnded.lastItem(listOf(short, live, video)))
        assertNull(MediaEnded.lastItem(listOf(short)))
    }

    @Test fun mediaWiring() {
        val btn = kt("PlaybackButtons.kt")
        assertTrue(btn.contains("override fun play()"))
        assertTrue(btn.contains("override fun setPlayWhenReady"))
        assertTrue(btn.contains("MediaEnded.reportState"))
        assertTrue(btn.contains("Playback.cancelAutoplay()") && btn.contains("super.seekTo(0)"))
        val pb = kt("Playback.kt")
        assertTrue(pb.contains("if (ended) player.play()"))
        val svc = kt("PlaybackService.kt")
        assertTrue(svc.contains("setClearMediaItemsOnStop(false)"))
        assertTrue(svc.contains("MediaEnded.keepForeground"))
        assertTrue(svc.contains("setMediaButtonReceiver"))
        assertTrue(svc.contains("Intent.ACTION_MEDIA_BUTTON"))
        val mf = src("AndroidManifest.xml")
        assertTrue(mf.contains(".MediaButtonResume") && mf.contains("android.intent.action.MEDIA_BUTTON"))
    }

    // ---- B1) anti-streak ----

    @Test fun spreadNeverPutsSameChannelTwiceInARow() {
        val a1 = clip("a1xxxxxxxxx", "https://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa", "A")
        val a2 = clip("a2xxxxxxxxx", "https://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa", "A")
        val a3 = clip("a3xxxxxxxxx", "https://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa", "A")
        val b1 = clip("b1xxxxxxxxx", "https://www.youtube.com/channel/UCbbbbbbbbbbbbbbbbbbbbbb", "B")
        val c1 = clip("c1xxxxxxxxx", "https://www.youtube.com/channel/UCcccccccccccccccccccccc", "C")
        val out = ShortsSpread.spread(listOf(a1, a2, a3, b1, c1))
        assertEquals(listOf("a", "b", "a", "c", "a"), keys(out))
        for (i in 1 until out.size) assertTrue(ShortsSpread.key(out[i]) != ShortsSpread.key(out[i - 1]))
        // a run that cannot be split is held back, or kept at the end when asked
        assertEquals(listOf("a"), keys(ShortsSpread.spread(listOf(a1, a2, a3))))
        assertEquals(3, ShortsSpread.spread(listOf(a1, a2, a3), dropHeld = false).size)
    }

    @Test fun spreadRespectsNeighboursOnInsert() {
        val a1 = clip("a1xxxxxxxxx", "https://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa", "A")
        val b1 = clip("b1xxxxxxxxx", "https://www.youtube.com/channel/UCbbbbbbbbbbbbbbbbbbbbbb", "B")
        val keyA = ShortsSpread.key(a1)
        assertEquals(listOf("b", "a"), keys(ShortsSpread.spread(listOf(a1, b1), before = keyA)))
        assertEquals(listOf("b"), keys(ShortsSpread.spread(listOf(b1, a1), before = keyA, after = keyA)))
        // items with no channel at all never conflict
        val n1 = clip("n1xxxxxxxxx"); val n2 = clip("n2xxxxxxxxx")
        assertNull(ShortsSpread.key(n1))
        assertEquals(2, ShortsSpread.spread(listOf(n1, n2)).size)
    }

    @Test fun composeAndListsUseSpread() {
        val a = (1..6).map { clip("a${it}xxxxxxxxx".take(11), "https://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa", "A") }
        val b = (1..2).map { clip("b${it}xxxxxxxxx".take(11), "https://www.youtube.com/channel/UCbbbbbbbbbbbbbbbbbbbbbb", "B") }
        val page = ShortsDiscover.composePage(a + b, emptyList(), emptyList(), emptyList(), emptySet(), emptySet()).items
        for (i in 1 until page.size) assertTrue(ShortsSpread.key(page[i]) != ShortsSpread.key(page[i - 1]))
        assertTrue(kt("ShortsSaved.kt").contains("ShortsSpread.spread"))
        assertTrue(kt("ShortsPagerAdapter.kt").contains("ShortsSpread.spread"))
        assertTrue(kt("ShortsFeed.kt").contains("RELATED_PER_SEED"))
        assertEquals(2, ShortsDiscover.RELATED_PER_SEED)
    }

    @Test fun stampChannelOnTabItems() {
        val bare = clip("zzzzzzzzzzz")
        val s = ShortsSpread.stamp(bare, "https://www.youtube.com/channel/UCzzzzzzzzzzzzzzzzzzzzzz", "Z")
        assertEquals("https://www.youtube.com/channel/UCzzzzzzzzzzzzzzzzzzzzzz", s.channelUrl)
        assertEquals("Z", s.channel)
        val own = clip("yyyyyyyyyyy", "https://www.youtube.com/channel/UCyyyyyyyyyyyyyyyyyyyyyy", "Y")
        assertEquals(own, ShortsSpread.stamp(own, "https://other", "O"))
    }

    // ---- B4) hardened ChannelTabs.SHORTS ----

    private class FakePager(private val pages: MutableList<() -> List<VideoItem>>) : Pager {
        override val hasMore get() = pages.isNotEmpty()
        override suspend fun next(): List<VideoItem> = pages.removeAt(0).invoke()
    }

    @Test fun tabPagerSurvivesParseFailuresAndSkipsUnplayable() = runBlocking {
        val ok = clip("okxxxxxxxxx")
        val members = clip("mmxxxxxxxxx", members = true)
        val live = clip("lvxxxxxxxxx", live = true)
        val p = ShortsTabPager(FakePager(mutableListOf(
            { throw IllegalStateException("members lockup") },
            { listOf(ok, members, live) },
            { throw RuntimeException("x") },
            { throw RuntimeException("y") },
            { listOf(ok) },
        )), "https://www.youtube.com/channel/UCzzzzzzzzzzzzzzzzzzzzzz", "Z")
        assertTrue(p.next().isEmpty())
        assertTrue(p.hasMore)
        val page = p.next()
        assertEquals(listOf(ok.url), page.map { it.url })
        assertEquals("https://www.youtube.com/channel/UCzzzzzzzzzzzzzzzzzzzzzz", page[0].channelUrl)
        p.next(); p.next()
        assertFalse(p.hasMore) // two failures in a row: channel dropped
        assertTrue(kt("ShortsFeed.kt").contains("ShortsTabPager(Repo.channelTab("))
    }

    // ---- B2) retry ----

    @Test fun retryTapAndSkipRules() {
        assertTrue(ShortsTap.retryOnTap(true, true, false, 2f, 8f))
        assertFalse(ShortsTap.retryOnTap(false, true, false, 2f, 8f))  // no error → normal tap
        assertFalse(ShortsTap.retryOnTap(true, false, false, 2f, 8f))  // not the current page
        assertFalse(ShortsTap.retryOnTap(true, true, true, 2f, 8f))    // swipe cancelled
        assertFalse(ShortsTap.retryOnTap(true, true, false, 20f, 8f))  // moved
        assertTrue(ShortsLogic.skipAfterRetryFail(0, 2))
        assertFalse(ShortsLogic.skipAfterRetryFail(1, 2))
        assertFalse(ShortsLogic.skipAfterRetryFail(0, 0))
    }

    @Test fun retryWiring() {
        val pb = kt("ShortsPlayback.kt")
        assertTrue(pb.contains("override fun onPlayerError") && pb.contains("failRetry(currentUrl)"))
        assertTrue(pb.contains("ShortsStreamCache.get(url)?.let { ShortsCache.evictInfo(it) }"))
        assertTrue(pb.contains("val loadingNow = loadJob?.isActive == true"))
        assertTrue(pb.contains("val same = currentUrl == item.url && (loadJob?.isActive == true ||"))
        val ad = kt("ShortsPagerAdapter.kt")
        assertTrue(ad.contains("requestDisallowInterceptTouchEvent(true)"))
        assertTrue(ad.contains("ShortsTap.retryOnTap("))
        val c = kt("ShortsController.kt")
        assertTrue(c.contains("ShortsLogic.skipAfterRetryFail("))
    }

    // ---- B3) first clip ----

    @Test fun firstClipPrewarm() {
        assertTrue(kt("ShortsPlayback.kt").contains("fun prewarm("))
        val c = kt("ShortsController.kt")
        assertTrue(c.contains("ShortsPlayback.prewarm(root.context, head[0])"))
        assertTrue(c.contains("ShortsStreamCache.prefetch(head.drop(1)"))
        assertFalse(gradleText().contains("androidx.media3"))
    }
}
