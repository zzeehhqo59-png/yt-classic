package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.random.Random

class Features622Test {
    private fun v(id: String, unavailable: Boolean = false) = VideoItem(
        url = "https://www.youtube.com/watch?v=$id", title = id, channel = "c", channelUrl = null, thumb = null, avatar = null,
        durationSec = 60, views = 1, age = "", live = false, upcoming = false, members = false, scheduledEpochMs = 0, unavailable = unavailable,
    )

    @Before fun reset() { PlayQueue.clear(); PlayQueue.rng = Random.Default }

    @Test fun insertPlayNextAfterCurrent() {
        PlayQueue.start(listOf(v("a"), v("b"), v("c")), 0, "เพลย์")
        assertEquals(QueueAdd.Inserted, PlayQueue.playNext(v("x"), playing = true))
        assertEquals(listOf("a", "x", "b", "c"), PlayQueue.items().map { it.title })
        assertEquals("x", PlayQueue.peekNext()?.title)
        assertEquals("เพลย์ · 1/4", PlayQueue.snapshot.header())
    }

    @Test fun appendGoesToEnd() {
        PlayQueue.start(listOf(v("a"), v("b")), 0)
        assertEquals(QueueAdd.Appended, PlayQueue.add(v("z"), playing = true))
        assertEquals(listOf("a", "b", "z"), PlayQueue.items().map { it.title })
        assertEquals("b", PlayQueue.peekNext()?.title)
    }

    @Test fun duplicatePlayNextOrAddIsAlready() {
        PlayQueue.start(listOf(v("a"), v("b")), 0)
        assertEquals(QueueAdd.Already, PlayQueue.add(v("b"), playing = true))
        assertEquals(QueueAdd.Already, PlayQueue.playNext(v("a"), playing = true))
        assertEquals(listOf("a", "b"), PlayQueue.items().map { it.title })
    }

    @Test fun idlePlayNextOrAddStartsTheClip() {
        assertEquals(QueueAdd.Started, PlayQueue.playNext(v("solo"), playing = false))
        assertEquals("solo", PlayQueue.current?.title)
        PlayQueue.clear()
        assertEquals(QueueAdd.Started, PlayQueue.add(v("solo2"), playing = false))
        assertEquals("solo2", PlayQueue.current?.title)
        assertNull(PlayQueue.peekNext())
    }

    @Test fun openMiddleKeepsOtherItems() {
        PlayQueue.start(listOf(v("a"), v("b"), v("c"), v("d")), 0)
        PlayQueue.onOpen(v("c").url)
        assertEquals("c", PlayQueue.current?.title)
        assertEquals(listOf("a", "b", "c", "d"), PlayQueue.items().map { it.title })
        assertEquals("d", PlayQueue.peekNext()?.title)
        PlayQueue.onOpen(v("b").url)
        assertEquals("c", PlayQueue.peekNext()?.title)
    }

    @Test fun playlistAppendKeepsNameAndDoesNotDropPlaylistItems() {
        val first = PlayQueue.start(listOf(v("p1"), v("p2")), 0, "ซีซัน 1")
        assertEquals("p1", first?.title)
        PlayQueue.add(v("user"), playing = true)
        assertEquals("ซีซัน 1 · 1/3", PlayQueue.snapshot.header())
        PlayQueue.move(2, 1)
        assertEquals(listOf("p1", "user", "p2"), PlayQueue.items().map { it.title })
        PlayQueue.removeAt(1)
        assertEquals(listOf("p1", "p2"), PlayQueue.items().map { it.title })
        assertEquals("p1", PlayQueue.current?.title)
    }

    @Test fun repeatWrapsToFirstAndPrevWrapsToLast() {
        PlayQueue.start(listOf(v("a"), v("b"), v("c")), 0)
        assertNull(PlayQueue.peekPrev())
        PlayQueue.onOpen(v("c").url)
        assertNull(PlayQueue.peekNext())
        assertTrue(PlayQueue.toggleRepeat())
        assertEquals("a", PlayQueue.peekNext()?.title)
        assertEquals("b", PlayQueue.peekPrev()?.title)
        PlayQueue.onOpen(v("a").url)
        assertEquals("c", PlayQueue.peekPrev()?.title)
    }

    @Test fun shuffleNextIsDeterministicWithSeedAndSkipsCurrent() {
        PlayQueue.start(listOf(v("a"), v("b"), v("c"), v("d")), 0)
        PlayQueue.rng = Random(1)
        assertTrue(PlayQueue.toggleShuffle())
        val first = PlayQueue.peekNext()!!.title
        assertTrue(first in listOf("b", "c", "d"))
        PlayQueue.onOpen(v(first).url)
        val second = PlayQueue.peekNext()?.title
        if (second != null) assertTrue(second in listOf("a", "b", "c", "d") && second != first)
        PlayQueue.toggleShuffle()
        PlayQueue.onOpen(v("a").url)
        assertEquals("b", PlayQueue.peekNext()?.title)
    }

    @Test fun clearUpcomingKeepsCurrent() {
        PlayQueue.start(listOf(v("a"), v("b"), v("c")), 1)
        PlayQueue.clearUpcoming()
        assertEquals(listOf("b"), PlayQueue.items().map { it.title })
        assertEquals("b", PlayQueue.current?.title)
        assertNull(PlayQueue.peekNext())
    }

    @Test fun replaceCurrentOnOpenIncomingKeepsUpcoming() {
        PlayQueue.start(listOf(v("a"), v("b"), v("c")), 0)
        PlayQueue.onOpen(v("x").url, v("x"))
        assertEquals("x", PlayQueue.current?.title)
        assertEquals(listOf("x", "b", "c"), PlayQueue.items().map { it.title })
    }

    @Test fun stringsAndVersion() {
        val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
        fun src(path: String) = File(main, path).readText()
        for (name in listOf("VideoMenu.kt", "Sheets.kt")) {
            val t = src("java/com/bear/ytclassic/$name")
            assertFalse("$name still has เล่นเป็นเพลงถัดไป", t.contains("เล่นเป็นเพลงถัดไป"))
            assertTrue("$name must say เล่นถัดไป", t.contains("เล่นถัดไป"))
        }
        val dir = main.parentFile
        val gradle = listOf(File(dir, "build.gradle.kts"), File(dir.parentFile, "build.gradle.kts")).first { it.exists() }.readText()
        assertTrue(gradle.contains("versionName"))
        assertTrue(gradle.contains("versionCode"))
    }
}
