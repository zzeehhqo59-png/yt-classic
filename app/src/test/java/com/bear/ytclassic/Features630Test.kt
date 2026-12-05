package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features630Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun kt(name: String) = File(main, "java/com/bear/ytclassic/$name").readText()

    private val chA = "https://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa"
    private val chB = "https://www.youtube.com/channel/UCbbbbbbbbbbbbbbbbbbbbbb"

    private fun vid(id: String, chUrl: String? = null, ch: String = "", avatar: String? = null, short: Boolean = false, title: String = id) = VideoItem(
        url = if (short) "https://www.youtube.com/shorts/$id" else "https://www.youtube.com/watch?v=$id",
        title = title, channel = ch, channelUrl = chUrl, thumb = "t", avatar = avatar, durationSec = 15, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0, shortForm = short,
    )

    @Test fun versionIs630() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        val code = Regex("versionCode = (\\d+)").find(g)!!.groupValues[1].toInt()
        assertTrue(code >= 7030)
    }

    // ---- 1: Home avatar belongs to the real uploader ----
    @Test fun channelOwnerKeysAndSameChannel() {
        assertEquals("UCaaaaaaaaaaaaaaaaaaaaaa", ChannelOwner.key("https://m.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa/videos"))
        assertEquals("@bear", ChannelOwner.key("https://www.youtube.com/@Bear/shorts"))
        assertTrue(ChannelOwner.sameChannel("https://youtube.com/@bear", "https://www.youtube.com/@BEAR?x=1"))
        assertFalse(ChannelOwner.sameChannel(chA, chB))
        assertFalse(ChannelOwner.sameChannel(null, null))
    }

    @Test fun feedKeepsOtherUploaderAndFillsOnlyOwnOrUnknown() {
        val other = vid("x1", chB, "B", avatar = null)
        val kept = ChannelOwner.fillFromSource(other, chA, "A", "avA")
        assertEquals(chB, kept.channelUrl)
        assertEquals("B", kept.channel)
        assertNull(kept.avatar)
        val unknown = ChannelOwner.fillFromSource(vid("x2"), chA, "A", "avA")
        assertEquals(chA, unknown.channelUrl)
        assertEquals("avA", unknown.avatar)
        val own = ChannelOwner.fillFromSource(vid("x3", chA, ""), chA, "A", "avA")
        assertEquals("avA", own.avatar)
        assertEquals("A", own.channel)
    }

    @Test fun pickAvatarNeverBorrowsAnotherChannel() {
        assertEquals("real", ChannelOwner.pickAvatar("real", chB, "item", chA))
        assertNull(ChannelOwner.pickAvatar(null, chB, "item", chA))
        assertEquals("item", ChannelOwner.pickAvatar(null, chA, "item", chA))
        assertEquals("item", ChannelOwner.pickAvatar(null, null, "item", chA))
    }

    @Test fun uploaderAvatarCacheIsBounded() {
        UploaderAvatars.clear()
        for (i in 0 until UploaderAvatars.CAP + 20) UploaderAvatars.put("https://www.youtube.com/@c$i", "a$i")
        assertNull(UploaderAvatars.get("https://www.youtube.com/@c0"))
        assertEquals("a${UploaderAvatars.CAP + 19}", UploaderAvatars.get("https://youtube.com/@C${UploaderAvatars.CAP + 19}"))
        UploaderAvatars.clear()
    }

    @Test fun feedWiringUsesRealOwnerAndNewCache() {
        val feed = kt("Feed.kt")
        assertTrue(feed.contains("ChannelOwner.fillFromSource"))
        assertTrue(feed.contains("withRealAvatars"))
        assertTrue(feed.contains("feed.v2.cache"))
        assertTrue(kt("Playback.kt").contains("ChannelOwner.pickAvatar"))
        assertTrue(kt("WatchHeader.kt").contains("ChannelOwner.pickAvatar"))
    }

    // ---- 2: Shorts shows the real uploader ----
    @Test fun shortsOwnerPrefersStreamInfoUploader() {
        val stamped = vid("s1", chA, "Subscribed A", avatar = "avA", short = true)
        val o = ShortsOwner.resolve(stamped, "Real B", chB, "avB", null)
        assertEquals("Real B", o.name); assertEquals(chB, o.url); assertEquals("avB", o.avatar)
        // real uploader known but no avatar yet: never show A's avatar or name
        val p = ShortsOwner.resolve(stamped, null, chB, null, null)
        assertEquals(chB, p.url); assertNull(p.avatar); assertEquals("", p.name)
        // not loaded yet: placeholder from the list
        val q = ShortsOwner.resolve(stamped, null, null, null, null)
        assertEquals(chA, q.url); assertEquals("avA", q.avatar); assertEquals("Subscribed A", q.name)
    }

    @Test fun shortsWiringCachesOnlyRealAvatars() {
        val prep = kt("ShortsPrepare.kt")
        assertFalse(prep.contains("info.uploaderAvatars.pick(88) ?: item.avatar"))
        assertTrue(prep.contains("channelName"))
        assertTrue(kt("ShortsPagerAdapter.kt").contains("ShortsPlayback.owner(item)"))
        assertTrue(kt("ShortsController.kt").contains("ShortsPlayback.owner(item)"))
        assertEquals("shorts_discover_batch_v2", ShortsSaved.KEY)
    }

}
