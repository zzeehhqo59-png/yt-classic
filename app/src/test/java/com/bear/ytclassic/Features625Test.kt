package com.bear.ytclassic

import com.google.android.exoplayer2.text.Cue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Features625Test {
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

    @Test fun versionIsPinnedInGradle() {
        val gradle = gradleText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
    }

    @Test fun centerPlacementIsBottomCenter() {
        val p = Captions.placement(Captions.POS_CENTER)
        assertEquals(0.92f, p.line, 0f)
        assertEquals(Cue.LINE_TYPE_FRACTION, p.lineType)
        assertEquals(Cue.ANCHOR_TYPE_END, p.lineAnchor)
        assertEquals(0.5f, p.position, 0f)
        assertEquals(Cue.ANCHOR_TYPE_MIDDLE, p.positionAnchor)
        assertEquals(0.86f, p.size, 0f)
    }

    @Test fun rightPlacementIsOnTheRight() {
        val p = Captions.placement(Captions.POS_RIGHT)
        assertEquals(0.92f, p.line, 0f)
        assertEquals(Cue.LINE_TYPE_FRACTION, p.lineType)
        assertEquals(Cue.ANCHOR_TYPE_END, p.lineAnchor)
        assertEquals(0.98f, p.position, 0f)
        assertEquals(Cue.ANCHOR_TYPE_END, p.positionAnchor)
        assertEquals(0.44f, p.size, 0f)
    }

    @Test fun repositionOverridesStreamCueLine() {
        val stream = Cue.Builder().setText("hi")
            .setLine(0.85f, Cue.LINE_TYPE_FRACTION)
            .setLineAnchor(Cue.ANCHOR_TYPE_END)
            .setPosition(0.5f)
            .setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE)
            .build()
        val mid = Captions.reposition(stream, Captions.POS_CENTER)
        assertEquals(0.92f, mid.line, 0f)
        assertEquals(Cue.ANCHOR_TYPE_END, mid.lineAnchor)
        assertEquals(0.5f, mid.position, 0f)
        val right = Captions.reposition(stream, Captions.POS_RIGHT)
        assertEquals(0.98f, right.position, 0f)
        assertEquals(Cue.ANCHOR_TYPE_END, right.positionAnchor)
        assertEquals(0.44f, right.size, 0f)
        val bottom = Captions.reposition(stream, Captions.POS_BOTTOM)
        assertEquals(0.92f, bottom.line, 0f)
        assertEquals(0.5f, bottom.position, 0f)
    }

    @Test fun captionsApplyRewritesCuesFromPlayer() {
        val apply = src("java/com/bear/ytclassic/CaptionsApply.kt")
        assertTrue(apply.contains("onCues"))
        assertTrue(apply.contains("CueGroup"))
        assertTrue(apply.contains("Captions.reposition"))
        assertTrue(apply.contains("setCues"))
        assertTrue(apply.contains("setApplyEmbeddedStyles(false)"))
        assertTrue(src("java/com/bear/ytclassic/WatchTracks.kt").contains("CaptionsApply.applyTo(playerView.subtitleView, player)"))
        assertTrue(src("java/com/bear/ytclassic/ShortsPlayback.kt").contains("CaptionsApply.applyTo"))
        assertTrue(src("java/com/bear/ytclassic/SettingsCaptions.kt").contains("Captions.reposition"))
    }

    @Test fun discoverFillFirstDoesNotAwaitRelated() {
        val feed = src("java/com/bear/ytclassic/ShortsFeed.kt")
        assertTrue(feed.contains("startRelated"))
        assertTrue(feed.contains("fillBuf"))
        assertTrue(feed.contains("ShortsDiscover.FILL_TIMEOUT_MS"))
        assertTrue(feed.contains("ShortsDiscover.FIRST_WAIT_MS"))
        assertFalse(src("java/com/bear/ytclassic/ShortsDiscover.kt").contains("FILL_FILTER"))
        assertFalse(src("java/com/bear/ytclassic/ShortsDiscover.kt").contains("HASH_QUERY"))
        assertTrue(feed.contains("pump("))
        assertFalse(
            "first next() must not await related before fill",
            feed.contains("val relD = async { if (related.hasMore)") ||
                (feed.contains("relD.await()") && feed.contains("fillD.await()")),
        )
        val c = src("java/com/bear/ytclassic/ShortsController.kt")
        assertTrue(c.contains("startDiscoverRelated"))
        assertTrue(c.contains("feed first page"))
        assertTrue(c.contains("fromSession"))
    }

    @Test fun shortsKeepsNeighborsAndCache() {
        val pb = src("java/com/bear/ytclassic/ShortsPlayback.kt")
        assertTrue(pb.contains("swapTo"))
        assertTrue(pb.contains("rotateBack"))
        assertTrue(pb.contains("rotateForward"))
        assertTrue(pb.contains("reusePrepared"))
        assertTrue(pb.contains("ShortsCache.wrap"))
        assertTrue(pb.contains("savedPos"))
        assertTrue(pb.contains("prevItem"))
        val cache = src("java/com/bear/ytclassic/ShortsCache.kt")
        assertTrue(cache.contains("SimpleCache"))
        assertTrue(cache.contains("LeastRecentlyUsedCacheEvictor"))
        assertTrue(cache.contains("StandaloneDatabaseProvider"))
        assertTrue(cache.contains("CacheDataSource"))
        assertTrue(cache.contains("FLAG_IGNORE_CACHE_ON_ERROR"))
        assertTrue(cache.contains("96L * 1024 * 1024"))
        val adapter = src("java/com/bear/ytclassic/ShortsPagerAdapter.kt")
        assertTrue(adapter.contains("items.getOrNull(position - 1)"))
        val c = src("java/com/bear/ytclassic/ShortsController.kt")
        assertTrue(c.contains("prevItem"))
    }
}
