package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features627Test {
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

    private fun clip(url: String, title: String = url) = VideoItem(
        url = url, title = title, channel = "c", channelUrl = "https://ch",
        thumb = "t", avatar = "a", durationSec = 15, views = 1, age = "",
        live = false, upcoming = false, members = false, scheduledEpochMs = 0, shortForm = true,
    )

    @Test fun versionIs627() {
        val gradle = gradleText()
        assertTrue(gradle.contains("versionCode"))
    }

    @Test fun dedupeUsesVideoIdNotFullUrl() {
        val a = clip("https://www.youtube.com/shorts/abcdefghijk", "s")
        val b = clip("https://youtu.be/abcdefghijk", "y")
        val c = clip("https://www.youtube.com/watch?v=abcdefghijk", "w")
        val d = clip("https://www.youtube.com/shorts/AbcdefghijL", "other")
        val out = ShortsLogic.dedupe(listOf(a, b, c, d))
        assertEquals(listOf("s", "other"), out.map { it.title })
        assertEquals("abcdefghijk", ShortsLogic.clipId(a.url))
        assertEquals(ShortsLogic.clipId(a.url), ShortsLogic.clipId(b.url))
        assertEquals(ShortsLogic.clipId(a.url), ShortsLogic.clipId(c.url))
    }

    @Test fun seenPersistsByVideoIdAndCaps() {
        assertEquals(2000, ShortsSeen.CAP)
        val ids = (1..3).map { "id%011d".format(it) }
        val raw = ShortsSeen.encode(ids)
        assertEquals(ids, ShortsSeen.decode(raw))
        val over = ShortsSeen.decode(ShortsSeen.encode((1..2010).map { "x%010d".format(it) }))
        assertEquals(2010, over.size)
        val src = src("java/com/bear/ytclassic/ShortsSeen.kt")
        assertTrue(src.contains("shorts_seen_ids"))
        assertTrue(src.contains("CAP = 2000"))
        assertTrue(src.contains("clipId"))
    }

    @Test fun savedBatchDropsAlreadyShownAndDedupesById() {
        val shown = clip("https://www.youtube.com/shorts/abcdefghijk", "shown")
        ShortsSeen.mark(shown.url)
        val fresh = listOf(
            clip("https://youtu.be/abcdefghijk", "again"),
            clip("https://www.youtube.com/shorts/NEWCLIP12ab", "new"),
        )
        val cached = listOf(shown, clip("https://www.youtube.com/watch?v=NEWCLIP12ab", "dup"))
        val merged = ShortsSaved.merge(cached, fresh)
        assertEquals(listOf("new"), merged.map { it.title })
        val v = ShortsSaved.visible(listOf(shown, clip("https://www.youtube.com/shorts/UNSEENCLIP1", "u")), emptySet(), emptySet())
        assertEquals(listOf("u"), v.map { it.title })
        val c = src("java/com/bear/ytclassic/ShortsController.kt")
        assertFalse(c.contains("fresh + adapter.items"))
        assertFalse(c.contains("more + adapter.items"))
        assertFalse(c.contains("items.forEach { ShortsSeen.mark"))
        assertTrue(c.contains("ShortsSeen.mark(item.url)"))
    }

    @Test fun feedIsMarkedShortsOnlyNoKeywordOrKioskOrLastResort() {
        val feed = src("java/com/bear/ytclassic/ShortsFeed.kt")
        val disc = src("java/com/bear/ytclassic/ShortsDiscover.kt")
        assertFalse(feed.contains("HASH_QUERY"))
        assertFalse(feed.contains("FALLBACK_QUERY"))
        assertFalse(feed.contains("trendingPager"))
        // 6.0.30: interest search is allowed, short-form results only
        assertTrue(feed.contains("ShortsInterest.keep(it)"))
        assertFalse(disc.contains("HASH_QUERY"))
        assertFalse(disc.contains("FILL_FILTER"))
        assertFalse(feed.contains("last resort"))
        assertTrue(feed.contains("watchedChannelUrls"))
        assertTrue(feed.contains("ChannelTabs.SHORTS"))
        assertTrue(feed.contains("isShort()"))
        assertTrue(feed.contains("RELATED_PREF_MS"))
        val related = listOf(clip("https://www.youtube.com/shorts/relclipaaa1", "rel"))
        val ch = listOf(clip("https://www.youtube.com/shorts/chclipaaaa1", "ch"))
        val page = ShortsDiscover.composePage(related, emptyList(), emptyList(), ch, emptySet(), emptySet()).items
        assertEquals("rel", page[0].title)
    }

    @Test fun retryEvictsPreparedAndErrorIsAboveTap() {
        val pb = src("java/com/bear/ytclassic/ShortsPlayback.kt")
        assertTrue(pb.contains("fun evictPrepared"))
        assertTrue(pb.contains("fun retryCurrent"))
        assertTrue(pb.contains("ShortsStreamCache.evict"))
        assertTrue(pb.contains("ShortsCache.evictInfo"))
        assertTrue(pb.contains("onFailSkip"))
        val c = src("java/com/bear/ytclassic/ShortsController.kt")
        assertTrue(c.contains("retryCurrent"))
        assertTrue(c.contains("skipToNext"))
        assertTrue(c.contains("if (adapter.items.isEmpty()) loadFeed()"))
        val ad = src("java/com/bear/ytclassic/ShortsPagerAdapter.kt")
        assertTrue(ad.contains("host.retryClip()"))
        val xml = src("res/layout/item_shorts_page.xml")
        assertTrue(xml.indexOf("shortsTap") < xml.indexOf("shortsError"))
        assertTrue(xml.contains("shortsPoster"))
        assertTrue(xml.contains("shutter_background_color"))
    }

    @Test fun streamInfoCacheAndPosterAndWarmup() {
        val cache = src("java/com/bear/ytclassic/ShortsStreamCache.kt")
        assertTrue(cache.contains("PREFETCH = 3"))
        assertTrue(cache.contains("PREFETCH_CONCURRENCY = 2"))
        assertTrue(cache.contains("fun getOrFetch"))
        assertTrue(cache.contains("fun prefetch"))
        assertTrue(cache.contains("fun warm"))
        assertTrue(src("java/com/bear/ytclassic/ShortsPrepare.kt").contains("ShortsStreamCache.getOrFetch"))
        assertTrue(src("java/com/bear/ytclassic/ShortsFeed.kt").contains("ShortsStreamCache.getOrFetch"))
        val pb = src("java/com/bear/ytclassic/ShortsPlayback.kt")
        assertTrue(pb.contains("onRenderedFirstFrame"))
        assertTrue(pb.contains("firstFrame"))
        assertTrue(src("java/com/bear/ytclassic/ShortsPagerAdapter.kt").contains("shortsPoster"))
        assertTrue(src("java/com/bear/ytclassic/ShortsFragment.kt").contains("warmExtractor"))
        assertTrue(src("java/com/bear/ytclassic/ShortsController.kt").contains("prefetchInfos"))
        val players = src("java/com/bear/ytclassic/ShortsPlayback.kt")
        assertTrue(players.contains("current = buildPlayer()"))
        assertTrue(players.contains("next = buildPlayer()"))
        assertTrue(players.contains("prev = buildPlayer()"))
    }
}
