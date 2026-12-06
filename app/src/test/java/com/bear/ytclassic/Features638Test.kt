package com.bear.ytclassic

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/** 6.3.8 news: official list, category roll-up, Home/search/related/Shorts rules, DB v9, wiring. */
class Features638Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private val off = "UCrFDdD-EE05N7gjwZho2wqw" // Thairath News (on the list)
    private val am = "UCbbbbbbbbbbbbbbbbbbbbbb"
    private fun src(name: String) = File(main, "java/com/bear/ytclassic/$name").readText()

    private fun v(id: String, ch: String = "UCaaaaaaaaaaaaaaaaaaaaaa", ageDays: Double = 0.5, live: Boolean = false, kind: Int = 0, undated: Boolean = false) = VideoItem(
        url = "https://www.youtube.com/watch?v=$id", title = id, channel = ch, channelUrl = "https://www.youtube.com/channel/$ch",
        thumb = null, avatar = null, durationSec = 60, views = 1, age = "", live = live, upcoming = false, members = false,
        scheduledEpochMs = 0, uploadedMs = if (undated) 0 else now - (ageDays * day).toLong(), kind = kind,
    )
    private fun ids(l: List<VideoItem>) = l.map { it.title }
    private fun amateur() { NewsCategory.remember("u1", am, true); NewsCategory.remember("u2", am, true) }

    @Before fun setUp() {
        NewsChannels.setForTest(NewsChannels.parse(File(main, "assets/news-channels.json").readText()))
        NewsCategory.clearForTest()
    }
    @After fun tearDown() { NewsChannels.setForTest(emptySet()); NewsCategory.clearForTest() }

    // ---- list ----
    @Test fun bundledListHas93VerifiedIds() {
        val arr = org.json.JSONArray(File(main, "assets/news-channels.json").readText())
        assertEquals(93, arr.length())
        val ids = (0 until arr.length()).map { arr.getJSONObject(it).getString("channelId") }
        assertEquals(93, ids.toSet().size)
        ids.forEach { assertTrue(it, Regex("UC[A-Za-z0-9_-]{22}").matches(it)) }
        assertTrue(NewsChannels.parse(arr.toString()).containsAll(ids))
    }

    @Test fun officialByIdOrHandleOnly() {
        assertTrue(NewsChannels.isOfficial("https://www.youtube.com/channel/$off"))
        assertTrue(NewsChannels.isOfficial("https://www.youtube.com/@thairathnews"))
        assertTrue(NewsChannels.isOfficial("https://www.youtube.com/@ThairathNews/videos"))
        assertFalse("name-alike is not official", NewsChannels.isOfficial("https://www.youtube.com/@thairathnews_fan"))
        assertFalse(NewsChannels.isOfficial(null))
        assertFalse(NewsChannels.isOfficial("https://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa"))
    }

    // ---- category ----
    @Test fun categoryExactString() {
        assertTrue(NewsCategory.isNewsCategory("News & Politics"))
        assertTrue(NewsCategory.isNewsCategory(" news & politics "))
        assertFalse(NewsCategory.isNewsCategory("Music"))
        assertFalse(NewsCategory.isNewsCategory("News"))
        assertFalse(NewsCategory.isNewsCategory(null))
    }

    @Test fun amateurRollupNeedsTwoNewsAndNoOther() {
        NewsCategory.remember("u1", am, true)
        assertFalse(NewsCategory.isAmateurChannel(am))
        NewsCategory.remember("u1", am, true) // same video again: no double vote
        assertFalse(NewsCategory.isAmateurChannel(am))
        NewsCategory.remember("u2", am, true)
        assertTrue(NewsCategory.isAmateurChannel(am))
        NewsCategory.remember("u3", am, false)
        assertFalse("one non-news video clears it", NewsCategory.isAmateurChannel(am))
        NewsCategory.remember("u3", am, true)
        assertTrue("re-vote replaces the old one", NewsCategory.isAmateurChannel(am))
        assertTrue(News.isAmateur(v("x", ch = am)))
        assertTrue(News.isNews(v("x", ch = am)))
    }

    @Test fun officialIsNeverAmateur() {
        NewsCategory.remember("a", off, true); NewsCategory.remember("b", off, true)
        assertFalse(News.isAmateur(v("n", ch = off)))
        assertTrue(News.isOfficial(v("n", ch = off)))
    }

    @Test fun openedNewsVideoIsNewsEvenFromUnknownChannel() {
        val ch = "UCcccccccccccccccccccccc"
        NewsCategory.remember(v("seen").url, ch, true)
        assertTrue(News.isAmateur(v("seen", ch = ch)))
        assertFalse(News.isNews(v("other", ch = ch)))
    }

    // ---- Home ----
    @Test fun homeDropsOfficialNewsOlderThan2DaysOrUndated() {
        assertFalse(News.tooOldForHome(v("fresh", off, 1.5), now))
        assertTrue(News.tooOldForHome(v("old", off, 2.5), now))
        assertTrue(News.tooOldForHome(v("undated", off, undated = true), now))
        assertFalse("live is current", News.tooOldForHome(v("live", off, live = true, undated = true), now))
        assertFalse("not news", News.tooOldForHome(v("other", ageDays = 30.0), now))
        amateur()
        assertFalse("amateur news is never hidden", News.tooOldForHome(v("am", am, 9.0), now))
    }

    @Test fun amateurDemotedNotHidden() {
        amateur()
        val out = News.demoteAmateur(listOf(v("a1", am), v("n1"), v("o1", off), v("a2", am), v("n2")))
        assertEquals(listOf("n1", "o1", "n2", "a1", "a2"), ids(out))
    }

    // ---- search ----
    @Test fun searchFloatsOfficialOnlyWithThreeOrMore() {
        val two = listOf(v("x1"), v("o1", off), v("x2"), v("o2", off))
        assertEquals(ids(two), ids(News.floatOfficial(two)))
        val three = listOf(v("x1"), v("o1", off), v("x2"), v("c1", off, kind = 1), v("x3"), v("o2", off))
        assertEquals(listOf("o1", "c1", "o2", "x1", "x2", "x3"), ids(News.floatOfficial(three)))
    }

    // ---- related / autoplay ----
    @Test fun relatedSkipsNewsOnlyWhenCurrentIsNotNews() {
        amateur()
        val list = listOf(v("o1", off), v("n1"), v("a1", am), v("n2"))
        assertEquals(listOf("n1", "n2"), ids(News.relatedFor(list, currentIsNews = false)))
        assertEquals(ids(list), ids(News.relatedFor(list, currentIsNews = true)))
    }

    @Test fun userQueueIsNeverFiltered() {
        val pb = src("Playback.kt")
        assertTrue(pb.contains("fun nextItem(): VideoItem? = if (offline) null else PlayQueue.peekNext() ?: relatedItem()"))
        assertTrue(pb.contains("_state.value.info?.let { NewsWatch.related(it) }?.firstOrNull"))
        assertFalse(src("PlayQueue.kt").contains("News"))
        assertEquals(2, Regex("NewsWatch\\.related\\(st\\.info\\)").findAll(src("WatchLayer.kt")).count())
    }

    // ---- Shorts ----
    @Test fun shortsOfficialNewsTwoDaysUndatedFirstThree() {
        val page1 = listOf(v("d1", off, 0.5), v("d2", off, 3.0), v("u1", off, undated = true), v("u2", off, undated = true))
        val (k1, n1) = News.shortsKeep(true, page1, now, 0)
        assertEquals(listOf("d1", "u1", "u2"), ids(k1))
        val page2 = listOf(v("u3", off, undated = true), v("u4", off, undated = true))
        val (k2, n2) = News.shortsKeep(true, page2, now, n1)
        assertEquals(listOf("u3"), ids(k2)); assertEquals(3, n2)
        assertEquals(ids(page1), ids(News.shortsKeep(false, page1, now, 0).first))
    }

    // ---- DB v8 -> v9 ----
    @Test fun migration8to9KeepsDataAndIsRepeatable() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { c ->
            c.createStatement().use { st ->
                // v8 tables that hold user data
                st.execute("CREATE TABLE subs (url TEXT PRIMARY KEY, name TEXT NOT NULL, avatar TEXT, subscribers INTEGER NOT NULL DEFAULT -1, added INTEGER NOT NULL)")
                st.execute(Db.historyDdl("history"))
                st.execute(HiddenRecs.ddl())
                st.execute("INSERT INTO subs (url, name, added) VALUES ('https://www.youtube.com/channel/$off', 'T', 1)")
                st.execute("INSERT INTO history (url, title, watched_at, position_ms, length_ms) VALUES ('u', 't', 5, 1000, 9000)")
                st.execute("INSERT INTO hidden_recs (target, kind, channel_key, at) VALUES ('x', 0, 'k', 1)")
                // onUpgrade(8, 9) = createV9 = NewsCategory.ddl(); run twice (safe if it already exists)
                st.execute(NewsCategory.ddl()); st.execute(NewsCategory.ddl())
                st.executeQuery("SELECT COUNT(*) FROM subs").use { assertEquals(1, it.getInt(1)) }
                st.executeQuery("SELECT position_ms FROM history WHERE url='u'").use { assertEquals(1000, it.getInt(1)) }
                st.executeQuery("SELECT COUNT(*) FROM hidden_recs").use { assertEquals(1, it.getInt(1)) }
            }
            c.prepareStatement(NewsCategory.UPSERT).use { p ->
                for (news in listOf(0, 1)) { p.setString(1, "v"); p.setInt(2, news); p.setString(3, off); p.setLong(4, 10); p.executeUpdate() }
            }
            c.createStatement().use { st ->
                st.executeQuery(NewsCategory.SELECT).use { assertTrue(it.next()); assertEquals(1, it.getInt(2)); assertFalse(it.next()) }
            }
            c.prepareStatement(NewsCategory.PRUNE).use { p -> p.setLong(1, 11); p.executeUpdate() }
            c.createStatement().use { st -> st.executeQuery("SELECT COUNT(*) FROM news_cat").use { assertEquals(0, it.getInt(1)) } }
        }
        val db = src("Db.kt")
        assertTrue("v9 or later", Regex("const val VERSION = (\\d+)").find(db)!!.groupValues[1].toInt() >= 9)
        assertTrue(db.contains("if (o < 9) createV9(db)"))
        assertTrue(db.contains("createV8(db); createV9(db)"))
        assertTrue(db.contains("db.execSQL(NewsCategory.ddl())"))
    }

    // ---- wiring ----
    @Test fun subsPageUntouched() {
        listOf("Tabs.kt", "SubsRelevant.kt", "SubsRelevantRow.kt", "SubsFeedOrder.kt", "SubsSections.kt", "Feed.kt").forEach {
            assertFalse(it, src(it).contains("News"))
        }
        val rec = src("Recommender.kt")
        assertFalse("row candidates have no news rule", rec.substringAfter("fun subsCandidates").substringBefore("fun homePager").contains("News"))
        assertTrue(src("Tabs.kt").contains("VideoAdapter(true, showNew = true)"))
    }

    @Test fun homeWiring() {
        val rec = src("Recommender.kt")
        assertTrue(rec.contains("News.tooOldForHome(v, now)"))
        assertTrue(rec.contains("News.tooOldForHome(it, now)"))
        assertTrue(rec.contains("News.demoteAmateur(capped)"))
        assertTrue(rec.contains("hist.filterNot { News.isNews(it.video) }"))
        assertTrue(rec.contains("relatedSeeds(tasteHist.map"))
        assertTrue(src("MainActivity.kt").contains("showNew = true, newsBadge = true"))
    }

    @Test fun badgeOnlyHomeChannelPageSearchChannels() {
        assertTrue(src("SearchActivity.kt").contains("VideoAdapter(false, newsBadge = true)"))
        assertTrue(src("ChannelChrome.kt").contains("R.id.newsBadge"))
        assertFalse("not on the watch page", src("WatchHeader.kt").contains("News"))
        assertTrue(src("VideoAdapter.kt").contains("if (big && badgeFor(it))"))
        assertTrue(File(main, "res/layout/item_channel_header.xml").readText().contains("@+id/newsBadge"))
    }

    @Test fun playbackNewsRules() {
        val pb = src("Playback.kt")
        assertTrue(pb.contains("if (live || noResume()) 0 else withContext(dbIo) { History.position(item.url) }"))
        assertTrue(pb.contains("if (live || noResume() || qualities.isEmpty()"))
        assertTrue(pb.contains("NewsCategory.record(item.url, full.channelUrl"))
        assertTrue(pb.contains(".setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !appVisible || _audioOnly.value)"))
        assertTrue(src("Repo.kt").contains("if (NewsPrefs.search) News.floatOfficial(page) else page"))
        assertTrue(src("ShortsFeed.kt").contains("News.shortsKeep(newsCh, dated"))
    }

    @Test fun audioButtonAndSettings() {
        assertTrue(File(main, "res/layout/activity_watch.xml").readText().contains("@+id/btnAudioOnly"))
        assertTrue(src("WatchAudioOnly.kt").contains("(news && NewsPrefs.audioButton) || on"))
        assertTrue(src("SettingsPages.kt").contains("a.open(NEWS)"))
        assertTrue(src("SettingsActivity.kt").contains("SettingsPages.NEWS -> SettingsNews.page(rows)"))
        val page = src("SettingsNews.kt")
        listOf("oldHome", "demoteAmateur", "signals", "badge", "search", "autoplay", "audioButton", "noResume", "shorts").forEach {
            assertTrue(it, page.contains("NewsPrefs.$it = it"))
        }
    }

    @Test fun noLongPressAnywhere() {
        File(main, "java").walkTopDown().filter { it.extension == "kt" }.forEach {
            assertFalse(it.name, it.readText().contains("setOnLongClickListener"))
        }
    }

    @Test fun prefsDefaultOnWithoutStorage() {
        assertTrue(NewsPrefs.oldHome && NewsPrefs.autoplay && NewsPrefs.noResume && NewsPrefs.shorts)
    }

    @Test fun versionIs638() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        // 6.3.9 moved on; only check the code never goes backwards
        assertTrue(Regex("versionCode = (\\d+)").find(g)!!.groupValues[1].toInt() >= 7040)
    }
}
