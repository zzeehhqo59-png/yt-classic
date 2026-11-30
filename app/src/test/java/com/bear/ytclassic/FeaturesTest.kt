package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FeaturesTest {
    private fun v(id: String, unavailable: Boolean = false, members: Boolean = false, live: Boolean = false) = VideoItem(
        url = "https://www.youtube.com/watch?v=$id", title = id, channel = "c", channelUrl = null, thumb = null, avatar = null,
        durationSec = 60, views = 1, age = "", live = live, upcoming = false, members = members, scheduledEpochMs = 0, unavailable = unavailable,
    )

    @Before fun resetQueue() { PlayQueue.clear() }

    // ---- play queue: add / play next ----

    @Test fun addWhenIdleStartsAsCurrent() {
        assertFalse(PlayQueue.active)
        assertEquals(QueueAdd.Started, PlayQueue.add(v("q1"), playing = false))
        assertEquals("q1", PlayQueue.current?.title)
        assertNull(PlayQueue.peekNext())
        assertTrue(PlayQueue.active)
    }

    @Test fun playNextInsertsAheadOfAddToQueue() {
        PlayQueue.add(v("later"), playing = false)
        assertEquals(QueueAdd.Inserted, PlayQueue.playNext(v("soon"), playing = true))
        assertEquals(listOf("later", "soon"), PlayQueue.items().map { it.title })
        assertEquals("soon", PlayQueue.peekNext()?.title)
        PlayQueue.onOpen(v("soon").url)
        assertEquals("soon", PlayQueue.current?.title)
        assertNull(PlayQueue.peekNext())
        assertEquals("later", PlayQueue.peekPrev()?.title)
    }

    @Test fun userAddAppendsAfterPlaylistItems() {
        val list = listOf(v("a"), v("b"), v("c"))
        PlayQueue.start(list, 0)
        assertEquals(QueueAdd.Appended, PlayQueue.add(v("extra"), playing = true))
        assertEquals("b", PlayQueue.peekNext()?.title)
        PlayQueue.onOpen(v("b").url)
        assertEquals("c", PlayQueue.peekNext()?.title)
        PlayQueue.onOpen(v("c").url)
        assertEquals("extra", PlayQueue.peekNext()?.title)
    }

    @Test fun queueSkipsUnplayableUserItems() {
        PlayQueue.add(v("good"), playing = false)
        assertEquals(QueueAdd.Rejected, PlayQueue.add(v("bad", unavailable = true), playing = true))
        assertEquals("good", PlayQueue.current?.title)
        assertNull(PlayQueue.peekNext())
    }

    @Test fun playNextOnAlreadyQueuedDoesNotMove() {
        PlayQueue.add(v("a"), playing = false)
        PlayQueue.add(v("b"), playing = true)
        assertEquals(QueueAdd.Already, PlayQueue.playNext(v("b"), playing = true))
        assertEquals(listOf("a", "b"), PlayQueue.items().map { it.title })
    }

    @Test fun startPlaylistReplacesSession() {
        PlayQueue.add(v("extra"), playing = false)
        PlayQueue.start(listOf(v("a"), v("b")), 0)
        assertEquals("b", PlayQueue.peekNext()?.title)
        assertEquals(listOf("a", "b"), PlayQueue.items().map { it.title })
    }

    @Test fun openingUnknownUrlLeavesQueue() {
        PlayQueue.add(v("q1"), playing = false)
        PlayQueue.onOpen("https://www.youtube.com/watch?v=other")
        assertEquals("q1", PlayQueue.current?.title)
    }

    // ---- autoplay offer ----

    @Test fun autoplayUsesQueueEvenWhenSwitchIsOff() {
        assertEquals("q", Autoplay.nextAfterEnd(autoplayOn = false, offline = false, live = false, queued = v("q"), related = v("r"))?.title)
    }

    @Test fun autoplayUsesRelatedOnlyWhenSwitchIsOn() {
        assertEquals("r", Autoplay.nextAfterEnd(autoplayOn = true, offline = false, live = false, queued = null, related = v("r"))?.title)
        assertNull(Autoplay.nextAfterEnd(autoplayOn = false, offline = false, live = false, queued = null, related = v("r")))
    }

    @Test fun autoplaySkipsWhenOfflineOrLive() {
        assertNull(Autoplay.nextAfterEnd(true, offline = true, live = false, queued = v("q"), related = v("r")))
        assertNull(Autoplay.nextAfterEnd(true, offline = false, live = true, queued = v("q"), related = v("r")))
    }

    @Test fun autoplayOfferExpiresAfterDelay() {
        val offer = Autoplay.Offer(v("n"), startedAtMs = 1_000, delayMs = 5_000)
        assertEquals(5_000, offer.remainingMs(1_000))
        assertEquals(1_000, offer.remainingMs(5_000))
        assertFalse(offer.expired(5_999))
        assertTrue(offer.expired(6_000))
        assertEquals(0, offer.remainingMs(9_000))
    }

    // ---- previous button ----

    @Test fun prevRestartsAfterFiveSecondsEvenIfHistoryExists() {
        assertTrue(PlaybackNav.shouldRestart(positionMs = 5001, hasPrev = true))
        assertFalse(PlaybackNav.shouldRestart(positionMs = 5000, hasPrev = true))
        assertFalse(PlaybackNav.shouldRestart(positionMs = 0, hasPrev = true))
    }

    @Test fun prevRestartsWhenThereIsNoPreviousVideo() {
        assertTrue(PlaybackNav.shouldRestart(positionMs = 0, hasPrev = false))
        assertTrue(PlaybackNav.shouldRestart(positionMs = 1000, hasPrev = false))
    }

    // ---- mini player when leaving the watch page ----

    @Test fun miniPlayerShowsOnChannelOpenedFromWatch() {
        assertTrue(MiniPlayerBar.shouldShow(pip = false, watchForeground = false, hasItem = true))
        assertFalse(MiniPlayerBar.shouldShow(pip = false, watchForeground = true, hasItem = true))
        assertFalse(MiniPlayerBar.shouldShow(pip = true, watchForeground = false, hasItem = true))
        assertFalse(MiniPlayerBar.shouldShow(pip = false, watchForeground = false, hasItem = false))
    }

    // ---- captions ----

    @Test fun captionFontSizes() {
        assertEquals(14f, Captions.fontSp(Captions.SIZE_SMALL))
        assertEquals(20f, Captions.fontSp(Captions.SIZE_NORMAL))
        assertEquals(28f, Captions.fontSp(Captions.SIZE_LARGE))
        assertEquals(20f, Captions.fontSp(99))
    }

    @Test fun captionPickIsOffWhenDisabledOrEmpty() {
        val tracks = listOf(Captions.Track("en", "English", auto = false))
        assertNull(Captions.pick(tracks, enabled = false, preferredLang = "en"))
        assertNull(Captions.pick(emptyList(), enabled = true, preferredLang = "en"))
    }

    @Test fun captionPickPrefersStoredLanguageIncludingRegionalTag() {
        val tracks = listOf(
            Captions.Track("en", "English", auto = false),
            Captions.Track("th-TH", "ไทย", auto = false),
            Captions.Track("th", "ไทย (อัตโนมัติ)", auto = true),
        )
        assertEquals("th-TH", Captions.pick(tracks, enabled = true, preferredLang = "th")?.language)
        assertEquals("en", Captions.pick(tracks, enabled = true, preferredLang = "en-US")?.language)
    }

    @Test fun captionPickPrefersNonAutoOfSameLanguage() {
        val tracks = listOf(
            Captions.Track("en", "English (auto)", auto = true),
            Captions.Track("en", "English", auto = false),
        )
        assertEquals(false, Captions.pick(tracks, enabled = true, preferredLang = "en")?.auto)
    }

    @Test fun captionPickDefaultsToThaiThenNonAuto() {
        val tracks = listOf(
            Captions.Track("en", "English", auto = false),
            Captions.Track("th", "ไทย", auto = false),
        )
        assertEquals("th", Captions.pick(tracks, enabled = true, preferredLang = null)?.language)
        val noThai = listOf(
            Captions.Track("en", "English (auto)", auto = true),
            Captions.Track("ja", "日本語", auto = false),
        )
        assertEquals("ja", Captions.pick(noThai, enabled = true, preferredLang = "")?.language)
    }

    // ---- audio tracks ----

    @Test fun audioMenuHiddenWhenOnlyOneTrack() {
        val one = listOf(AudioTracks.Track("orig", "ต้นฉบับ", "en", original = true))
        assertFalse(AudioTracks.showMenu(one))
        assertTrue(AudioTracks.showMenu(one + AudioTracks.Track("th", "ไทย", "th", original = false)))
    }

    @Test fun audioPickUsesPreferredLanguageThenOriginal() {
        val tracks = listOf(
            AudioTracks.Track("en", "English", "en", original = true),
            AudioTracks.Track("th", "ไทย", "th", original = false),
            AudioTracks.Track("ja", "日本語", "ja", original = false),
        )
        assertEquals("th", AudioTracks.pick(tracks, preferredLang = "th")?.language)
        assertEquals("en", AudioTracks.pick(tracks, preferredLang = "ko")?.language)
        assertEquals("en", AudioTracks.pick(tracks, preferredLang = null)?.language)
    }

    @Test fun audioPickFallsBackToFirstWhenNoOriginalAndNoPreference() {
        val tracks = listOf(
            AudioTracks.Track("th", "ไทย", "th", original = false),
            AudioTracks.Track("ja", "日本語", "ja", original = false),
        )
        assertEquals("th", AudioTracks.pick(tracks, preferredLang = "")?.id)
    }

    @Test fun audioGroupsByTrackId() {
        val streams = listOf(
            AudioTracks.Stream("a", "English", "en", original = true),
            AudioTracks.Stream("a", "English", "en", original = true),
            AudioTracks.Stream("b", "ไทย", "th", original = false),
        )
        val groups = AudioTracks.group(streams)
        assertEquals(2, groups.size)
        assertEquals(listOf("a", "b"), groups.map { it.id })
        assertTrue(groups.first().original)
    }

    @Test fun audioLabelMarksOriginalAndDubbed() {
        assertTrue(AudioTracks.label("English", "en", original = true, dubbed = false).contains("ต้นฉบับ"))
        assertTrue(AudioTracks.label("ไทย", "th", original = false, dubbed = true).contains("พากย์"))
    }
}
