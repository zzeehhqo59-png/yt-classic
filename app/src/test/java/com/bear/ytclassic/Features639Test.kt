package com.bear.ytclassic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** 6.3.9: share-in links, share at time, search hint, DB v10, groups, saved playlists, backup, Takeout zip, history, downloads, RYD. */
class Features639Test {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private fun src(name: String) = File(main, "java/com/bear/ytclassic/$name").readText()
    private val vid = "dQw4w9WgXcQ"

    private fun v(id: String, ch: String = "UCaaaaaaaaaaaaaaaaaaaaaa", kind: Int = 0, live: Boolean = false, members: Boolean = false) = VideoItem(
        url = "https://www.youtube.com/watch?v=$id", title = id, channel = ch, channelUrl = "https://www.youtube.com/channel/$ch",
        thumb = null, avatar = null, durationSec = 60, views = 1, age = "", live = live, upcoming = false, members = members,
        scheduledEpochMs = 0, uploadedMs = 0, kind = kind,
    )

    // ---- 1. share-in link parser ----
    @Test fun parsesVideoLinksWithTimeAndShorts() {
        assertEquals(SharedLink.Video(vid, false, 90), SharedLinkParser.parse("ดูนี่ https://youtu.be/$vid?t=90 สนุก"))
        assertEquals(SharedLink.Video(vid, false, 90), SharedLinkParser.parseUrl("https://www.youtube.com/watch?v=$vid&t=1m30s"))
        assertEquals(SharedLink.Video(vid, false, 0), SharedLinkParser.parseUrl("https://m.youtube.com/watch?v=$vid&list=PLabcdefgh"))
        assertEquals(SharedLink.Video(vid, true, 0), SharedLinkParser.parseUrl("https://youtube.com/shorts/$vid?si=x"))
        assertEquals(SharedLink.Video(vid, false, 0), SharedLinkParser.parseUrl("https://music.youtube.com/watch?v=$vid"))
        assertEquals(SharedLink.Video(vid, false, 0), SharedLinkParser.parseUrl("https://www.youtube.com/live/$vid"))
        assertEquals(SharedLink.Video(vid, false, 0), SharedLinkParser.parseUrl("https://www.youtube.com/embed/$vid"))
        assertEquals("https://www.youtube.com/shorts/$vid", SharedLink.Video(vid, true).url)
    }

    @Test fun parsesPlaylistsChannelsAndRejectsTheRest() {
        assertEquals(SharedLink.Playlist("PLabcdefgh"), SharedLinkParser.parseUrl("https://www.youtube.com/playlist?list=PLabcdefgh"))
        assertEquals(SharedLink.Playlist("PLabcdefgh"), SharedLinkParser.parseUrl("https://www.youtube.com/watch?list=PLabcdefgh"))
        assertEquals(SharedLink.PrivateList, SharedLinkParser.parse("https://www.youtube.com/playlist?list=WL"))
        assertEquals(SharedLink.Unsupported, SharedLinkParser.parseUrl("https://www.youtube.com/watch?list=RDxyz123"))
        assertEquals(SharedLink.Channel("https://www.youtube.com/@MuseThailand"), SharedLinkParser.parseUrl("https://www.youtube.com/@MuseThailand/videos"))
        val uc = "UC" + "a".repeat(22)
        assertEquals(SharedLink.Channel("https://www.youtube.com/channel/$uc"), SharedLinkParser.parseUrl("https://youtube.com/channel/$uc"))
        assertEquals(SharedLink.Unsupported, SharedLinkParser.parseUrl("https://www.youtube.com/results?search_query=x"))
        assertEquals(SharedLink.Unsupported, SharedLinkParser.parse("https://example.com/watch?v=$vid"))
        assertEquals(SharedLink.Unsupported, SharedLinkParser.parse(null))
        assertEquals(SharedLink.Unsupported, SharedLinkParser.parseUrl("https://youtu.be/short"))
    }

    @Test fun timeFormats() {
        assertEquals(90, SharedLinkParser.timeSec("90"))
        assertEquals(90, SharedLinkParser.timeSec("90s"))
        assertEquals(3723, SharedLinkParser.timeSec("1h2m3s"))
        assertEquals(90, SharedLinkParser.timeSec("01:30"))
        assertEquals(0, SharedLinkParser.timeSec("abc"))
        assertEquals("https://www.youtube.com/playlist?list=PLx1", SharedLinkParser.canonicalPlaylist("https://m.youtube.com/watch?v=$vid&list=PLx1&index=3"))
    }

    @Test fun sharedStartOnlyInsideTheVideo() {
        assertEquals(90_000L, SharedStart.pick(90_000, false, 600_000))
        assertNull(SharedStart.pick(90_000, true, 600_000))
        assertNull(SharedStart.pick(700_000, false, 600_000))
        assertNull(SharedStart.pick(null, false, 600_000))
        assertEquals(5_000L, SharedStart.pick(5_000, false, 0))
    }

    // ---- 2/3. open elsewhere, share at time ----
    @Test fun shareAtTime() {
        assertEquals("https://youtu.be/$vid?t=83", LinkShare.atTimeUrl("https://www.youtube.com/watch?v=$vid", 83, false))
        assertNull(LinkShare.atTimeUrl("https://www.youtube.com/watch?v=$vid", 4, false))
        assertNull(LinkShare.atTimeUrl("https://www.youtube.com/watch?v=$vid", 83, true))
        assertNull(LinkShare.atTimeUrl("https://www.youtube.com/shorts/$vid", 83, false))
        assertEquals("1:23", LinkShare.clock(83)); assertEquals("1:02:03", LinkShare.clock(3723))
        assertEquals(vid, LinkShare.videoId("https://youtu.be/$vid"))
    }

    // ---- 7. search hint ----
    @Test fun searchHintLine() {
        assertEquals("คุณหมายถึง " to " หรือไม่", SearchHint.line("tayler swift", SearchHint.of("taylor swift", false)))
        assertEquals("แสดงผลของ " to "", SearchHint.line("tayler swift", SearchHint.of("taylor swift", true)))
        assertNull(SearchHint.line("Taylor Swift", SearchHint.of("taylor swift", false)))
        assertNull(SearchHint.of("  ", false))
    }

    // ---- 18. DB v9 -> v10 ----
    private fun v9(c: Connection) = c.createStatement().use { st ->
        st.execute("CREATE TABLE playlists (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, created INTEGER NOT NULL)")
        st.execute("CREATE TABLE playlist_items (playlist_id INTEGER NOT NULL, url TEXT NOT NULL, title TEXT, channel TEXT, channel_url TEXT, thumb TEXT, avatar TEXT, duration INTEGER, views INTEGER, uploaded_ms INTEGER, added INTEGER NOT NULL, PRIMARY KEY(playlist_id, url))")
        st.execute(Db.addShortFormColumnSql("playlist_items"))
        st.execute("INSERT INTO playlists (id, name, created) VALUES (1, 'ดูภายหลัง', 0), (2, 'Mix', 1), (3, 'Empty', 2)")
        // ดูภายหลัง was newest first; others oldest first (ties by url)
        st.execute("INSERT INTO playlist_items (playlist_id, url, added) VALUES (1,'a',10),(1,'b',30),(1,'c',20),(2,'x',5),(2,'z',1),(2,'y',5)")
    }
    private fun order(c: Connection, id: Long): List<String> = c.prepareStatement("SELECT url FROM playlist_items WHERE playlist_id=? ${PlaylistOrder.ORDER}").use { p ->
        p.setLong(1, id); p.executeQuery().use { r -> buildList { while (r.next()) add(r.getString(1)) } }
    }

    @Test fun migrationKeepsOrderAndAddsTables() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { c ->
            v9(c)
            c.createStatement().use { st -> DbV10.statements().forEach { st.execute(it) } }
            assertEquals(listOf("b", "c", "a"), order(c, 1))
            assertEquals(listOf("z", "x", "y"), order(c, 2))
            c.createStatement().use { st ->
                st.executeQuery("SELECT pos FROM playlist_items WHERE playlist_id=2 ORDER BY pos").use { r -> val l = buildList { while (r.next()) add(r.getInt(1)) }; assertEquals(listOf(1, 2, 3), l) }
                st.executeQuery("SELECT COUNT(*) FROM saved_playlists").use { assertEquals(0, it.getInt(1)) }
                st.executeQuery("SELECT COUNT(*) FROM sub_groups").use { assertEquals(0, it.getInt(1)) }
                st.executeQuery("SELECT COUNT(*) FROM sub_group_members").use { assertEquals(0, it.getInt(1)) }
                // CREATE IF NOT EXISTS parts can run again
                listOf(SavedPlaylists.DDL, SubGroups.DDL_GROUPS, SubGroups.DDL_MEMBERS).forEach { st.execute(it) }
            }
            // new videos: top of ดูภายหลัง, end of others
            fun next(id: Long) = c.prepareStatement(PlaylistOrder.nextPosSql(id == 1L)).use { p -> p.setLong(1, id); p.executeQuery().use { it.getLong(1) } }
            assertEquals(0L, next(1)); assertEquals(4L, next(2)); assertEquals(1L, next(3))
            c.prepareStatement("INSERT INTO playlist_items (playlist_id, url, added, pos) VALUES (1, 'new', 40, ?)").use { p -> p.setLong(1, next(1)); p.executeUpdate() }
            assertEquals("new", order(c, 1).first())
            // a saved drag order
            val moved = PlaylistOrder.move(order(c, 2), 0, 2)
            c.prepareStatement(PlaylistOrder.SET_POS).use { p -> moved.forEachIndexed { i, u -> p.setLong(1, i + 1L); p.setLong(2, 2); p.setString(3, u); p.executeUpdate() } }
            assertEquals(listOf("x", "y", "z"), order(c, 2))
        }
        val db = src("Db.kt")
        assertTrue(db.contains("const val VERSION = 10"))
        assertTrue(db.contains("if (o < 10) createV10(db)"))
        assertTrue(db.contains("createV9(db); createV10(db)"))
        assertTrue(db.contains("PlaylistOrder.ORDER"))
    }

    @Test fun moveIsPure() {
        assertEquals(listOf(2, 3, 1), PlaylistOrder.move(listOf(1, 2, 3), 0, 2))
        assertEquals(listOf(3, 1, 2), PlaylistOrder.move(listOf(1, 2, 3), 2, 0))
        assertEquals(listOf(1, 2, 3), PlaylistOrder.move(listOf(1, 2, 3), 5, 0))
    }

    // ---- 8. groups ----
    @Test fun groupFilterOnlyNarrows() {
        val a = "UC" + "a".repeat(22); val b = "UC" + "b".repeat(22)
        val items = listOf(v("v1", a), v("v2", b), v("v3", a))
        val keys = SubGroupFilter.keys(setOf("https://www.youtube.com/channel/$a"))
        assertEquals(listOf("v1", "v3"), SubGroupFilter.feed(items, keys).map { it.title })
        assertEquals(items, SubGroupFilter.feed(items, null))
        val subs = listOf(Channel("https://www.youtube.com/channel/$a", "A", null), Channel("https://www.youtube.com/channel/$b", "B", null))
        assertEquals(listOf("A"), SubGroupFilter.channels(subs, keys).map { it.name })
        assertEquals(emptyList<VideoItem>(), SubGroupFilter.feed(items, emptySet()))
    }

    // ---- 12. saved playlists ----
    @Test fun savedPlaylistKeyIsCanonical() {
        assertEquals(SavedPlaylists.key("https://www.youtube.com/playlist?list=PLq"), SavedPlaylists.key("https://m.youtube.com/watch?v=$vid&list=PLq"))
    }

    // ---- 9. backup ----
    private class Jdbc(val c: Connection) : BackupSql {
        private fun bind(p: java.sql.PreparedStatement, args: List<Any?>) = args.forEachIndexed { i, a -> p.setObject(i + 1, a) }
        override fun query(sql: String, args: List<Any?>): List<Map<String, Any?>> = c.prepareStatement(sql).use { p ->
            bind(p, args)
            p.executeQuery().use { r ->
                val md = r.metaData
                buildList { while (r.next()) add((1..md.columnCount).associate { i -> md.getColumnLabel(i) to r.getObject(i).let { if (it is Int) it.toLong() else it } }) }
            }
        }
        override fun exec(sql: String, args: List<Any?>): Int = c.prepareStatement(sql).use { p -> bind(p, args); p.executeUpdate() }
        override fun insert(sql: String, args: List<Any?>): Long {
            exec(sql, args); return c.createStatement().use { s -> s.executeQuery("SELECT last_insert_rowid()").use { it.getLong(1) } }
        }
        override fun <T> transaction(block: () -> T): T {
            c.autoCommit = false
            try { val r = block(); c.commit(); return r } catch (e: Throwable) { c.rollback(); throw e } finally { c.autoCommit = true }
        }
    }

    private fun schema(c: Connection) = c.createStatement().use { st ->
        st.execute("CREATE TABLE subs (url TEXT PRIMARY KEY, name TEXT NOT NULL, avatar TEXT, subscribers INTEGER NOT NULL DEFAULT -1, added INTEGER NOT NULL)")
        st.execute(Db.historyDdl("history")); st.execute(Db.addShortFormColumnSql("history"))
        val vdef = "url TEXT NOT NULL, title TEXT, channel TEXT, channel_url TEXT, thumb TEXT, avatar TEXT, duration INTEGER, views INTEGER, uploaded_ms INTEGER"
        st.execute("CREATE TABLE likes ($vdef, value INTEGER NOT NULL, at INTEGER NOT NULL, PRIMARY KEY(url))"); st.execute(Db.addShortFormColumnSql("likes"))
        st.execute("CREATE TABLE unavailable (url TEXT PRIMARY KEY, kind INTEGER NOT NULL, at INTEGER NOT NULL)")
        st.execute(HiddenRecs.ddl()); st.execute(NewsCategory.ddl())
        st.execute("CREATE TABLE playlists (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, created INTEGER NOT NULL)")
        st.execute("CREATE TABLE playlist_items (playlist_id INTEGER NOT NULL, $vdef, added INTEGER NOT NULL, PRIMARY KEY(playlist_id, url))")
        st.execute(Db.addShortFormColumnSql("playlist_items"))
        st.execute("INSERT INTO playlists (id, name, created) VALUES (1, 'ดูภายหลัง', 0)")
        DbV10.statements().forEach { st.execute(it) }
    }

    private fun dump(c: Connection, t: String): List<Map<String, Any?>> = Jdbc(c).query("SELECT * FROM $t ORDER BY 1, 2")

    private fun fill(c: Connection) = c.createStatement().use { st ->
        st.execute("INSERT INTO subs (url, name, added) VALUES ('https://www.youtube.com/channel/UC1', 'ช่อง \"หนึ่ง\"', 1)")
        st.execute("INSERT INTO history (url, title, watched_at, position_ms, length_ms, watch_count, short_form) VALUES ('h1', 'ดู', 100, 5000, 9000, 3, 1)")
        st.execute("INSERT INTO likes (url, title, value, at) VALUES ('l1', 'L', 1, 7)")
        st.execute("INSERT INTO unavailable (url, kind, at) VALUES ('u1', 2, 3)")
        st.execute("INSERT INTO hidden_recs (target, kind, channel_key, at) VALUES ('x', 0, 'k', 1)")
        st.execute("INSERT INTO news_cat (url, news, channel_key, at) VALUES ('n1', 1, 'k', 1)")
        st.execute("INSERT INTO playlists (id, name, created) VALUES (5, 'Mix', 9)")
        st.execute("INSERT INTO playlist_items (playlist_id, url, title, added, pos) VALUES (1, 'w1', 'W', 1, 0), (5, 'm1', 'M1', 2, 1), (5, 'm2', 'M2', 3, 2)")
        st.execute("INSERT INTO saved_playlists (url, title, count, saved_at) VALUES ('https://www.youtube.com/playlist?list=PL1', 'S', 12, 4)")
        st.execute("INSERT INTO sub_groups (id, name, created) VALUES (3, 'เพลง', 1)")
        st.execute("INSERT INTO sub_group_members (group_id, channel_url) VALUES (3, 'https://www.youtube.com/channel/UC1')")
    }

    @Test fun backupRoundTripReplaceRestoresEverything() {
        val prefs = mapOf("theme" to 2, "pip" to false, "dl_quality" to 720, "search_history" to "[\"a\"]", "last_open_at" to 5L,
            "shorts_seen_ids" to "[\"x:1\"]", "speed" to 1.25f, "tags" to setOf("b", "a"))
        val text = DriverManager.getConnection("jdbc:sqlite::memory:").use { c ->
            schema(c); fill(c)
            BackupCore.export(Jdbc(c), "6.3.9", 10, prefs, 1_800_000_000_000L).toString()
        }
        val p = BackupCore.parse(text)
        assertEquals(10, p.dbVersion); assertEquals(1, p.count("subs")); assertEquals(3, p.count("playlist_items"))
        assertFalse("device key skipped", p.prefs.containsKey("last_open_at"))
        assertEquals(2, p.prefs["theme"]); assertEquals(false, p.prefs["pip"]); assertEquals(1.25f, p.prefs["speed"]); assertEquals(setOf("a", "b"), p.prefs["tags"])
        assertEquals("[\"x:1\"]", p.prefs["shorts_seen_ids"])
        DriverManager.getConnection("jdbc:sqlite::memory:").use { src ->
            schema(src); fill(src)
            DriverManager.getConnection("jdbc:sqlite::memory:").use { dst ->
                schema(dst)
                dst.createStatement().use { it.execute("INSERT INTO subs (url, name, added) VALUES ('old', 'Old', 1)") }
                BackupCore.restore(Jdbc(dst), p, replace = true)
                for (t in BackupCore.TABLES) assertEquals(t, dump(src, t), dump(dst, t))
            }
        }
        assertEquals(mapOf("theme" to 2), BackupCore.prefsToApply(mapOf("theme" to 2), setOf("pip"), replace = false))
        assertEquals(emptyMap<String, Any>(), BackupCore.prefsToApply(mapOf("theme" to 2), setOf("theme"), replace = false))
        assertEquals(mapOf("theme" to 2), BackupCore.prefsToApply(mapOf("theme" to 2), setOf("theme"), replace = true))
    }

    @Test fun backupMergeKeepsMineAndAddsTheRest() {
        val text = DriverManager.getConnection("jdbc:sqlite::memory:").use { c -> schema(c); fill(c); BackupCore.export(Jdbc(c), "6.3.9", 10, emptyMap(), 1).toString() }
        val p = BackupCore.parse(text)
        DriverManager.getConnection("jdbc:sqlite::memory:").use { dst ->
            schema(dst)
            dst.createStatement().use { st ->
                st.execute("INSERT INTO subs (url, name, added) VALUES ('https://www.youtube.com/channel/UC1', 'ชื่อของฉัน', 1)")
                st.execute("INSERT INTO history (url, title, watched_at, position_ms, length_ms, watch_count) VALUES ('h1', 'old', 50, 1000, 9000, 5)")
                st.execute("INSERT INTO playlists (id, name, created) VALUES (2, 'Mix', 1)")
                st.execute("INSERT INTO playlist_items (playlist_id, url, added, pos) VALUES (2, 'mine', 1, 1), (2, 'm1', 1, 2)")
                st.execute("INSERT INTO sub_groups (id, name, created) VALUES (1, 'เพลง', 1)")
            }
            val r = BackupCore.restore(Jdbc(dst), p, replace = false)
            val s = Jdbc(dst)
            assertEquals("ชื่อของฉัน", s.query("SELECT name FROM subs").single()["name"])
            val h = s.query("SELECT * FROM history WHERE url='h1'").single()
            assertEquals(100L, h["watched_at"]); assertEquals(5000L, h["position_ms"]); assertEquals(5L, h["watch_count"])
            assertEquals(listOf("mine", "m1", "m2"), s.query("SELECT url FROM playlist_items WHERE playlist_id=2 ${PlaylistOrder.ORDER}").map { it["url"] })
            assertEquals(listOf("w1"), s.query("SELECT url FROM playlist_items WHERE playlist_id=1").map { it["url"] })
            assertEquals(2L, s.query("SELECT COUNT(*) AS n FROM playlists").single()["n"])
            assertEquals(1L, s.query("SELECT group_id FROM sub_group_members").single()["group_id"])
            assertEquals(0, r.added["subs"]); assertEquals(0, r.added["playlists"]); assertEquals(2, r.added["playlist_items"])
            // running the same merge again adds nothing
            val again = BackupCore.restore(Jdbc(dst), p, replace = false)
            assertEquals(0, again.added.values.sum())
        }
    }

    @Test fun backupRejectsOtherFiles() {
        for (bad in listOf("not json", "{\"subscriptions\":[]}", "{\"app\":\"YT Classic\",\"backupVersion\":99,\"tables\":{}}")) {
            try { BackupCore.parse(bad); throw AssertionError(bad) } catch (e: BackupCore.NotBackup) { assertTrue(e.message!!.isNotBlank()) }
        }
        assertEquals("yt-classic-backup-20261206.json", BackupCore.fileName(java.time.LocalDate.of(2026, 12, 6)))
        assertFalse(BackupCore.TABLES.contains("downloads"))
    }

    // ---- 10. Takeout zip ----
    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> files.forEach { (n, body) -> z.putNextEntry(ZipEntry(n)); z.write(body.toByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }

    @Test fun takeoutZipAnyLanguage() {
        val a = "UC" + "a".repeat(22); val b = "UC" + "b".repeat(22)
        val csv = "รหัสช่อง,URL ของช่อง,ชื่อช่อง\n$a,http://www.youtube.com/channel/$a,ช่อง A\n$b,http://www.youtube.com/channel/$b,\"B, บี\"\n"
        val bytes = zip(
            "Takeout/YouTube และ YouTube Music/การติดตาม/การติดตาม.csv" to csv,
            "Takeout/YouTube และ YouTube Music/เพลย์ลิสต์/Mix.csv" to "รหัสวิดีโอ,เวลา\nUCshortvideo,2024\n$vid,2024\n",
            "Takeout/YouTube และ YouTube Music/ประวัติ/watch-history.json" to "[{\"title\":\"x\"}]",
            "Takeout/archive_browser.html" to "<html>",
        )
        assertTrue(SubsFormat.isZip(bytes))
        val got = SubsFormat.parseBytes(bytes)
        assertEquals(listOf("ช่อง A", "B, บี"), got.map { it.name })
        assertEquals(listOf("http://www.youtube.com/channel/$a", "http://www.youtube.com/channel/$b"), got.map { it.url })
        // a plain csv / json is still read the old way
        assertEquals(2, SubsFormat.parseBytes(csv.toByteArray()).size)
        assertFalse(SubsFormat.isZip(csv.toByteArray()))
        assertEquals(emptyList<Channel>(), SubsFormat.parseBytes(zip("x.txt" to "UC")))
    }

    // ---- 11. history ----
    @Test fun historyDayLabels() {
        val z = ZoneId.of("Asia/Bangkok")
        val now = ZonedDateTime.of(2026, 12, 6, 10, 0, 0, 0, z).toInstant().toEpochMilli()  // Sunday
        fun at(y: Int, m: Int, d: Int, h: Int = 12) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, z).toInstant().toEpochMilli()
        assertEquals("วันนี้", HistoryGrouping.label(at(2026, 12, 6, 0), now, z))
        assertEquals("เมื่อวาน", HistoryGrouping.label(at(2026, 12, 5, 23), now, z))
        assertEquals("วันพุธ", HistoryGrouping.label(at(2026, 12, 2), now, z))
        assertEquals("15 พฤศจิกายน", HistoryGrouping.label(at(2026, 11, 15), now, z))
        assertEquals("1 มกราคม 2568", HistoryGrouping.label(at(2025, 1, 1), now, z))
        val times = listOf(at(2026, 12, 6, 9), at(2026, 12, 6, 1), at(2026, 12, 5), at(2026, 12, 5, 8))
        assertEquals(listOf("วันนี้", null, "เมื่อวาน", null), times.indices.map { HistoryGrouping.headerAt(times, it, now, z) })
    }

    @Test fun historySearchSqlTakesWildcardsLiterally() {
        assertEquals("%50\\%%", HistoryGrouping.likePattern(" 50% "))
        DriverManager.getConnection("jdbc:sqlite::memory:").use { c ->
            c.createStatement().use { st ->
                st.execute(Db.historyDdl("history"))
                st.execute("INSERT INTO history (url, title, channel, watched_at) VALUES ('1','ลด 50% วันนี้','A',1),('2','ลด 500 บาท','B',2),('3','x','ช่อง_ข่าว',3),('4','y','ช่องaข่าว',4)")
            }
            fun find(q: String) = c.prepareStatement("SELECT url FROM history WHERE ${HistoryGrouping.SEARCH_WHERE} ORDER BY url").use { p ->
                val l = HistoryGrouping.likePattern(q); p.setString(1, l); p.setString(2, l); p.executeQuery().use { r -> buildList { while (r.next()) add(r.getString(1)) } }
            }
            assertEquals(listOf("1"), find("50%"))
            assertEquals(listOf("1", "2"), find("ลด"))
            assertEquals(listOf("3"), find("ช่อง_ข่าว"))
        }
    }

    // ---- 13. local playlists ----
    @Test fun watchedAndShuffle() {
        val items = listOf(v("a"), v("b"), v("c"))
        val prog = mapOf(items[0].url to 1000, items[1].url to 999)
        assertEquals(listOf("a"), PlaylistTools.watched(items, prog).map { it.title })
        assertEquals(-1, ShufflePlay.startIndex(listOf(false, false)))
        repeat(50) { val i = ShufflePlay.startIndex(listOf(false, true, false, true), Random(it)); assertTrue(i == 1 || i == 3) }
    }

    // ---- 14. caption files ----
    @Test fun captionChoice() {
        val t = listOf(SubtitlePick.Track("en", false), SubtitlePick.Track("en", true), SubtitlePick.Track("th", true), SubtitlePick.Track("ja", false))
        assertEquals(listOf(SubtitlePick.Track("th", true), SubtitlePick.Track("en", false)), SubtitlePick.choose(t, "th", "en"))
        assertEquals(listOf(SubtitlePick.Track("en", false)), SubtitlePick.choose(t, "", "en-US"))
        assertEquals(listOf(SubtitlePick.Track("en", false)), SubtitlePick.choose(t, "", null))
        assertEquals(emptyList<SubtitlePick.Track>(), SubtitlePick.choose(t, "ko", "ko"))
        val name = SubtitlePick.fileName(vid, SubtitlePick.Track("pt-BR", true))
        assertEquals("${vid}__pt-BR__a.vtt", name)
        assertEquals(SubtitlePick.Track("pt-BR", true), SubtitlePick.parseName(vid, name))
        assertNull(SubtitlePick.parseName("other123456", name))
    }

    // ---- 15. playlist download ----
    @Test fun playlistDownloadPlan() {
        val items = listOf(v("a"), v("b"), v("a"), v("c", live = true), v("d", members = true), v("e"), v("p", kind = 2))
        val rows = listOf(DlLogic.Row(1, v("b").url, false, 720, Downloads.DONE, 9_000_000), DlLogic.Row(2, v("e").url, true, 0, Downloads.FAILED, 0))
        val plan = PlaylistDownloadPlan.plan(items, rows)
        assertEquals(listOf("a", "e"), plan.queue.map { it.title })
        assertEquals(1, plan.already); assertEquals(3, plan.blocked)
        assertFalse(PlaylistDownloadPlan.needsConfirm(plan))
        assertTrue(PlaylistDownloadPlan.needsConfirm(PlaylistDownloadPlan.plan((1..51).map { v("id%09d".format(it)) }, emptyList())))
        assertTrue(PlaylistDownloadPlan.summary(plan).contains("2 วิดีโอ"))
    }

    @Test fun heightCap() {
        val hs = listOf(144, 360, 720, 1080)
        assertEquals(720, DlLogic.capHeight(hs, 720))
        assertEquals(360, DlLogic.capHeight(hs, 480))
        assertEquals(1080, DlLogic.capHeight(hs, 0))
        assertEquals(144, DlLogic.capHeight(listOf(240, 144), 100))
        assertNull(DlLogic.capHeight(emptyList(), 720))
    }

    // ---- 16. mobile data ----
    @Test fun networkPolicy() {
        val p = DlNetworkPolicy
        assertEquals(DlNetworkPolicy.Decision.GO, p.decide(p.ASK, metered = false))
        assertEquals(DlNetworkPolicy.Decision.ASK, p.decide(p.ASK, metered = true))
        assertEquals(DlNetworkPolicy.Decision.WAIT, p.decide(p.WIFI_ONLY, metered = true))
        assertEquals(DlNetworkPolicy.Decision.GO, p.decide(p.ALLOW, metered = true))
        assertTrue(p.mustWait(p.WIFI_ONLY, true, allowedOnce = false))
        assertFalse(p.mustWait(p.WIFI_ONLY, true, allowedOnce = true))
        assertFalse("ask mode never stops a running download", p.mustWait(p.ASK, true, false))
        assertFalse(p.mustWait(p.WIFI_ONLY, false, false))
        assertTrue(src("Db.kt").contains("p.getInt(\"dl_mobile\", DlNetworkPolicy.ASK)"))
    }

    // ---- 17. RYD ----
    @Test fun rydParseAndCache() {
        val ok = """{"id":"$vid","dateCreated":"2026-12-06T00:00:00Z","likes":18000000,"rawDislikes":6756,"rawLikes":40000,"dislikes":522567,"rating":4.9,"viewCount":1700000000,"deleted":false}"""
        assertEquals(522567L, Ryd.parse(ok)!!.dislikes)
        assertNull(Ryd.parse("""{"id":"x","likes":0,"dislikes":0,"viewCount":0,"rating":0,"deleted":false}"""))
        assertNull(Ryd.parse("""{"deleted":true,"likes":5,"dislikes":5}"""))
        assertNull(Ryd.parse("<html>"))
        assertTrue(Ryd.validId(vid)); assertFalse(Ryd.validId("bad")); assertFalse(Ryd.validId(null))
        val cache = Ryd.Cache(2)
        cache.put("a", null); cache.put("b", Ryd.Votes(1, 2, 3.0, 4)); cache.get("a"); cache.put("c", null)
        assertTrue(cache.has("a")); assertFalse(cache.has("b")); assertEquals(2, cache.size())
        assertTrue(cache.canAsk(0)); cache.tooMany(1000); assertFalse(cache.canAsk(60_999)); assertTrue(cache.canAsk(61_000))
    }

    // ---- 6. stable volume ----
    @Test fun stableVolumeRules() {
        val s = StableVolumeParams
        assertFalse(s.shouldAttach(true, 27, 5)); assertTrue(s.shouldAttach(true, 28, 5))
        assertFalse(s.shouldAttach(false, 34, 5)); assertFalse(s.shouldAttach(true, 34, 0))
        assertTrue(s.RATIO in 1.5f..6f && s.THRESHOLD_DB in -40f..-10f && s.LIMITER_DB in -6f..0f && s.POST_GAIN_DB in 0f..12f)
        assertTrue(src("Db.kt").contains("b(\"stable_volume\", false)"))
        assertTrue(src("Playback.kt").contains("StableVolume.bind(p)"))
    }

    // ---- wiring ----
    @Test fun defaultsAndWiring() {
        val db = src("Db.kt")
        assertTrue(db.contains("b(\"show_dislikes\", false)"))
        assertTrue(db.contains("b(\"dl_subs\", true)"))
        val manifest = File(main, "AndroidManifest.xml").readText()
        val share = manifest.substringAfter("ShareReceiverActivity").substringBefore("</activity>")
        assertTrue(share.contains("android.intent.action.SEND\"")); assertFalse(share.contains("SEND_MULTIPLE")); assertFalse(share.contains("VIEW"))
        assertTrue(share.contains("text/plain"))
        val svc = src("DownloadService.kt")
        assertTrue(svc.contains("DlNetwork.mustWait(this, next.id)")); assertTrue(svc.contains("throw WaitWifiException()"))
        assertTrue(svc.contains("SubtitleFiles.download"))
        assertTrue(src("Playback.kt").contains("if (live || noResume()) 0 else withContext(dbIo) { History.position(item.url) }"))
        assertTrue(src("SettingsPages.kt").contains("Return YouTube Dislike"))
        assertTrue(src("YtActivity.kt").contains("DlNetwork.onScreenStart(this)"))
    }

    @Test fun noLongPressAnywhere() {
        File(main, "java").walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach {
            val t = it.readText()
            assertFalse(it.name, t.contains("setOnLongClickListener") || t.contains("isLongPressDragEnabled() = true"))
        }
    }

    @Test fun versionIs639() {
        val g = File(main.parentFile.parentFile, "build.gradle.kts").readText()
        assertTrue(g.contains("versionName = \"6.3.9\""))
        assertTrue(g.contains("versionCode = 7041"))
    }
}
