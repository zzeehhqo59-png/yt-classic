package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

class Features615Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(path: String) = File(main, path).readText()
    private fun layout(name: String) = File(main, "res/layout/$name").readText()

    private fun clip(id: String, channel: String = "ch", channelUrl: String? = "https://www.youtube.com/channel/$id") = VideoItem(
        url = "https://www.youtube.com/shorts/$id",
        title = id, channel = channel, channelUrl = channelUrl,
        thumb = null, avatar = null, durationSec = 12, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0,
        shortForm = true,
    )

    @Test fun confirmedTapAfterSwipeDoesNotTogglePlay() {
        val slop = 16f
        // A completed swipe: pager left idle, then settled back to idle before the ~300ms confirm.
        assertEquals(
            ShortsTap.Action.Ignore,
            ShortsTap.onConfirmedTap(
                isCurrentPage = true,
                pagerLeftIdleDuringPointer = true,
                cancelled = false,
                travelPx = 0f,
                touchSlopPx = slop,
                chromeHidden = false,
            ),
        )
        // ViewPager2 cancelled the child pointer mid-swipe.
        assertEquals(
            ShortsTap.Action.Ignore,
            ShortsTap.onConfirmedTap(true, false, cancelled = true, travelPx = 0f, touchSlopPx = slop, chromeHidden = false),
        )
        // MOVE reached the child and exceeded slop.
        assertEquals(
            ShortsTap.Action.Ignore,
            ShortsTap.onConfirmedTap(true, false, cancelled = false, travelPx = slop + 1, touchSlopPx = slop, chromeHidden = false),
        )
        // Stale confirm from the previous page after the swap.
        assertEquals(
            ShortsTap.Action.Ignore,
            ShortsTap.onConfirmedTap(isCurrentPage = false, pagerLeftIdleDuringPointer = false, cancelled = false, travelPx = 0f, touchSlopPx = slop, chromeHidden = false),
        )
    }

    @Test fun idleTapTogglesPlayAndHiddenChromeRestores() {
        val slop = 16f
        assertEquals(
            ShortsTap.Action.TogglePlay,
            ShortsTap.onConfirmedTap(true, false, false, travelPx = slop, touchSlopPx = slop, chromeHidden = false),
        )
        assertEquals(
            ShortsTap.Action.RestoreChrome,
            ShortsTap.onConfirmedTap(true, false, false, travelPx = 0f, touchSlopPx = slop, chromeHidden = true),
        )
        assertEquals(5f, ShortsTap.travel(3f, 4f), 0.01f)
    }

    @Test fun handleAndQualityLabels() {
        assertEquals("@mychannel", ShortsClip.handle("Display", "https://www.youtube.com/@mychannel"))
        assertEquals("@Name", ShortsClip.handle("Name", null))
        assertEquals("", ShortsClip.handle("", null))
        assertEquals("อัตโนมัติ (720p)", ShortsClip.qualityMenuLabel(false, 720))
        assertEquals("1080p", ShortsClip.qualityMenuLabel(true, 1080))
        val choices = ShortsClip.qualityChoices(listOf(360, 720, 1080), autoIndex = 1)
        assertEquals(-1, choices.first().index)
        assertTrue(choices.first().label.contains("720p"))
        assertEquals(listOf(360, 720, 1080), choices.drop(1).map { it.label.removeSuffix("p").toInt() })
        assertEquals("1.2 หมื่น", ShortsClip.countLabel(12_000))
        assertEquals("", ShortsClip.countLabel(0))
    }

    @Test fun mixerDropsHiddenVideosAndChannels() {
        val a = clip("a", channelUrl = "https://www.youtube.com/channel/ca")
        val b = clip("b", channelUrl = "https://www.youtube.com/channel/cb")
        val c = clip("c", channelUrl = "https://www.youtube.com/channel/ca")
        val hiddenVideo = ShortsMixer.mix(listOf(listOf(a, b)), emptySet(), Random(1), hiddenVideos = setOf(a.url))
        assertEquals(listOf(b.url), hiddenVideo.map { it.url })
        val hiddenCh = ShortsMixer.mix(listOf(listOf(a, b, c)), emptySet(), Random(1), hiddenChannels = setOf(Recommender.channelKey(a)))
        assertEquals(listOf(b.url), hiddenCh.map { it.url })
        assertFalse(ShortsMixer.allowed(a, setOf(a.url), emptySet()))
        assertTrue(ShortsMixer.allowed(b, emptySet(), emptySet()))
    }

    @Test fun shortsUiHasNoRemixOrReportOrCommentInput() {
        val page = layout("item_shorts_page.xml")
        assertFalse(page.contains("รีมิกซ์") || page.contains("remix") || page.contains("Remix"))
        assertFalse(page.contains("shortsRemix") || page.contains("shortsThumb"))
        assertTrue(page.contains("shortsLike"))
        assertTrue(page.contains("shortsComment"))
        assertTrue(page.contains("shortsSave"))
        assertTrue(page.contains("shortsShare"))
        assertTrue(page.contains("shortsFollow"))
        assertTrue(page.contains("#FFFF0000") || page.contains("#FF0000"))
        val feed = layout("shorts_feed.xml")
        assertTrue(feed.contains("Shorts"))
        assertTrue(feed.contains("shortsMute"))
        assertTrue(feed.contains("shortsSearch"))
        assertTrue(feed.contains("shortsMore"))
        assertFalse(ShortsLayoutRules.rootTag(feed) == "include")
        assertFalse(ShortsLayoutRules.rootTag(page) == "include")
        assertFalse(ShortsLayoutRules.rootTag(layout("sheet_shorts_menu.xml")) == "include")
        assertFalse(ShortsLayoutRules.rootTag(layout("sheet_shorts_comments.xml")) == "include")
        val menu = layout("sheet_shorts_menu.xml") + src("java/com/bear/ytclassic/ShortsMenu.kt")
        assertTrue(menu.contains("คำอธิบายเกี่ยวกับวิดีโอ"))
        assertTrue(menu.contains("ล้างหน้าจอ"))
        assertTrue(menu.contains("คำบรรยายแทนเสียง"))
        assertTrue(menu.contains("คุณภาพ"))
        assertTrue(menu.contains("ไม่สนใจ"))
        assertTrue(menu.contains("ไม่ต้องแนะนำช่องนี้"))
        assertFalse(menu.contains("รายงาน"))
        assertFalse(menu.contains("ส่งความคิดเห็น"))
        val comments = layout("sheet_shorts_comments.xml")
        assertFalse(comments.contains("EditText") || comments.contains("editText") || comments.contains("commentInput"))
        assertTrue(comments.contains("ความคิดเห็น"))
        val rows = layout("item_shorts_comment.xml")
        assertTrue(rows.contains("cMore"))
        assertTrue(rows.contains("cDislike"))
        val commentKt = src("java/com/bear/ytclassic/ShortsComments.kt") + src("java/com/bear/ytclassic/Comments.kt")
        assertTrue(commentKt.contains("คัดลอกข้อความ"))
        assertTrue(commentKt.contains("CommentsInfo"))
        assertTrue(commentKt.contains("0.27.1 has no comment-sort"))
        assertFalse(comments.contains("ยอดนิยม") || comments.contains("sheetSort"))
        val adapter = src("java/com/bear/ytclassic/ShortsPagerAdapter.kt")
        assertTrue(adapter.contains("setIsLongpressEnabled(false)"))
        assertTrue(adapter.contains("ShortsTap.onConfirmedTap"))
        assertFalse(adapter.contains("setOnLongClickListener"))
        val gradle = File(main.parentFile, "build.gradle.kts").let { if (it.exists()) it else File(main.parentFile.parentFile, "build.gradle.kts") }.readText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
        assertFalse(gradle.contains("layoutRootCheck"))
        assertFalse(src("java/com/bear/ytclassic/ShortsLayoutRules.kt").contains("gradle"))
    }
}
