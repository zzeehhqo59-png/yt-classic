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

    // ---- 3: Shorts beyond his own channels ----
    @Test fun ownChannelsCappedAt25Percent() {
        val outside = (1..8).map { vid("o$it", "https://www.youtube.com/@out$it", "O$it", short = true) }
        val ownClips = (1..8).map { vid("w$it", if (it % 2 == 0) chA else chB, "own", short = true) }
        val ownKeys = setOf(Recommender.channelKey(chA, ""), Recommender.channelKey(chB, ""))
        val page = ShortsDiscover.composePage(outside.take(3), outside.drop(3).take(2), outside.drop(5), ownClips, ownKeys, emptySet())
        assertEquals(ShortsDiscover.PAGE, page.items.size)
        assertEquals(2, page.own)
        assertEquals(2, page.items.count { it.channel == "own" })
        assertEquals(6, page.related + page.hop2 + page.search)
        assertFalse(page.fallback)
    }

    @Test fun ownClipFoundByRelatedStillCountsAsOwn() {
        val rel = (1..8).map { vid("r$it", if (it <= 5) chA else "https://www.youtube.com/@x$it", "c", short = true) }
        val page = ShortsDiscover.composePage(rel, emptyList(), emptyList(), emptyList(), setOf(Recommender.channelKey(chA, "")), emptySet())
        assertTrue(page.items.count { it.channelUrl == chA } <= ShortsDiscover.ownQuota(ShortsDiscover.PAGE))
    }

    @Test fun neverEmptyFallsBackToOwnChannels() {
        val ownClips = (1..6).map { vid("f$it", if (it % 2 == 0) chA else chB, "own", short = true) }
        val keys = setOf(Recommender.channelKey(chA, ""), Recommender.channelKey(chB, ""))
        val waiting = ShortsDiscover.composePage(emptyList(), emptyList(), emptyList(), ownClips, keys, emptySet())
        assertTrue(waiting.items.isEmpty())
        val fb = ShortsDiscover.composePage(emptyList(), emptyList(), emptyList(), ownClips, keys, emptySet(), ownFallback = true)
        assertTrue(fb.fallback)
        assertEquals(6, fb.items.size)
        assertTrue(fb.summary(1).contains("ช่องของคุณ 6"))
    }

    @Test fun seenAndHiddenStillSkipped() {
        val rel = (1..4).map { vid("h$it", "https://www.youtube.com/@h$it", "H$it", short = true) }
        val page = ShortsDiscover.composePage(rel, emptyList(), emptyList(), emptyList(), emptySet(),
            seen = setOf(ShortsLogic.clipId(rel[0].url)), hiddenVideos = setOf(rel[1].url))
        assertEquals(listOf(rel[2].url, rel[3].url).toSet(), page.items.map { it.url }.toSet())
    }

    @Test fun seedsIncludeNormalVideosAfterShorts() {
        val s = vid("sh1", short = true)
        val n = vid("nv1")
        val seeds = ShortsDiscover.seedUrls(listOf(s), emptyList(), emptyList(), emptyList(), normal = listOf(n, s))
        assertEquals(listOf(s.url, n.url), seeds)
    }

    @Test fun interestQueriesFromTitles() {
        assertEquals("แมวน่ารัก ตลก #shorts", ShortsInterest.queries(listOf("แมวน่ารัก ตลก #cat #funny")).first())
        assertEquals("Minecraft speedrun world record #shorts", ShortsInterest.queries(listOf("Minecraft speedrun world record attempt | part 2")).first())
        assertEquals(1, ShortsInterest.queries(listOf("Cooking pasta", "cooking PASTA!!", "#x", "ab")).size)
        assertTrue(ShortsInterest.queries((1..10).map { "topic number $it" }).size <= ShortsInterest.MAX_QUERIES)
        assertTrue(ShortsInterest.keep(vid("k1", short = true)))
        assertFalse(ShortsInterest.keep(vid("k2")))
    }

    @Test fun feedWiringHasSearchHop2AndInfoLog() {
        val feed = kt("ShortsFeed.kt")
        assertTrue(feed.contains("Repo.searchPager(q, \"videos\", true)"))
        assertTrue(feed.contains("offerDerived"))
        assertTrue(feed.contains("hop2Ids"))
        assertTrue(feed.contains("ProblemLog.info"))
        assertFalse(feed.contains("Kiosk"))
        assertEquals("ข้อมูล", ProblemLogFormat.kindLabel(ProblemLogFormat.KIND_INFO))
    }
}
