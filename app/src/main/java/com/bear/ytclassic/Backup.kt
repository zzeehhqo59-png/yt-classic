package com.bear.ytclassic

import org.json.JSONArray
import org.json.JSONObject

/** Small SQL surface the backup needs (Android SQLite in the app, sqlite-jdbc in tests). */
interface BackupSql {
    /** Rows as column -> value (Long, Double, String, ByteArray or null). */
    fun query(sql: String, args: List<Any?> = emptyList()): List<Map<String, Any?>>
    /** Runs a write; returns the number of changed rows. */
    fun exec(sql: String, args: List<Any?> = emptyList()): Int
    /** Plain INSERT; returns the new row id. */
    fun insert(sql: String, args: List<Any?>): Long
    fun <T> transaction(block: () -> T): T
}

/**
 * 6.3.9 one-file backup (D10): every table the user made + settings, as JSON objects by column name,
 * so a later app version can read it (unknown columns are skipped). Downloads and caches are not included.
 */
object BackupCore {
    const val APP = "YT Classic"
    const val FORMAT = 1
    const val WATCH_LATER = 1L
    /** Parents before children (restore order). */
    val TABLES = listOf("subs", "history", "likes", "unavailable", "hidden_recs", "news_cat", "saved_playlists",
        "playlists", "playlist_items", "sub_groups", "sub_group_members")
    /** Device-only or cache keys that never go into a backup. */
    val PREFS_SKIP = setOf("last_played_at", "old_db_checked", "asked_notif", "last_open_at", "problem_log_last_copied_ms",
        "shorts_discover_batch_v2", "shorts_discover_batch", "settings_page")

    val labels = linkedMapOf("subs" to "ช่องที่ติดตาม", "history" to "ประวัติการดู", "playlists" to "เพลย์ลิสต์",
        "playlist_items" to "วิดีโอในเพลย์ลิสต์", "likes" to "วิดีโอที่ชอบ/ไม่ชอบ", "saved_playlists" to "เพลย์ลิสต์ที่บันทึกไว้",
        "sub_groups" to "กลุ่มช่อง", "hidden_recs" to "ไม่สนใจ/ไม่แนะนำ")

    fun fileName(date: java.time.LocalDate) = "yt-classic-backup-${date.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)}.json"

    // ---- export ----
    fun export(sql: BackupSql, appVersion: String, dbVersion: Int, prefs: Map<String, Any?>, now: Long): JSONObject {
        val tables = JSONObject()
        for (t in TABLES) {
            val arr = JSONArray()
            runCatching { sql.query("SELECT * FROM $t") }.getOrDefault(emptyList()).forEach { row ->
                val o = JSONObject()
                row.forEach { (k, v) -> if (v != null && v !is ByteArray) o.put(k, v) }
                arr.put(o)
            }
            tables.put(t, arr)
        }
        return JSONObject().put("app", APP).put("backupVersion", FORMAT).put("appVersion", appVersion).put("dbVersion", dbVersion)
            .put("createdAt", now).put("tables", tables).put("prefs", encodePrefs(prefs))
    }

    fun encodePrefs(all: Map<String, Any?>): JSONObject {
        val o = JSONObject()
        for ((k, v) in all.toSortedMap()) {
            if (k in PREFS_SKIP) continue
            val e = when (v) {
                is Boolean -> JSONObject().put("type", "b").put("value", v)
                is Int -> JSONObject().put("type", "i").put("value", v)
                is Long -> JSONObject().put("type", "l").put("value", v)
                is Float -> JSONObject().put("type", "f").put("value", v.toDouble())
                is String -> JSONObject().put("type", "s").put("value", v)
                is Set<*> -> JSONObject().put("type", "set").put("value", JSONArray(v.filterIsInstance<String>().sorted()))
                else -> null   // unknown type: skipped
            } ?: continue
            o.put(k, e)
        }
        return o
    }

    fun decodePrefs(o: JSONObject?): Map<String, Any> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, Any>()
        for (k in o.keys()) {
            if (k in PREFS_SKIP) continue
            val e = o.optJSONObject(k) ?: continue
            val v: Any = when (e.optString("type")) {
                "b" -> e.optBoolean("value")
                "i" -> e.optInt("value")
                "l" -> e.optLong("value")
                "f" -> e.optDouble("value").toFloat()
                "s" -> e.optString("value")
                "set" -> e.optJSONArray("value")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: continue
                else -> continue
            }
            out[k] = v
        }
        return out
    }

    // ---- read ----
    data class Parsed(val appVersion: String, val dbVersion: Int, val createdAt: Long, val tables: Map<String, List<JSONObject>>, val prefs: Map<String, Any>) {
        fun count(t: String) = tables[t]?.size ?: 0
    }

    class NotBackup(msg: String) : IllegalArgumentException(msg)

    fun parse(text: String): Parsed {
        val root = runCatching { JSONObject(text.removePrefix("\uFEFF")) }.getOrNull() ?: throw NotBackup("ไฟล์นี้ไม่ใช่ไฟล์สำรองของ YT Classic")
        if (root.optString("app") != APP || !root.has("tables")) throw NotBackup("ไฟล์นี้ไม่ใช่ไฟล์สำรองของ YT Classic")
        val v = root.optInt("backupVersion", 0)
        if (v < 1) throw NotBackup("ไฟล์สำรองเสียหาย")
        if (v > FORMAT) throw NotBackup("ไฟล์สำรองนี้มาจากแอปเวอร์ชันใหม่กว่า อัปเดตแอปก่อนแล้วลองอีกครั้ง")
        val t = root.getJSONObject("tables")
        val tables = TABLES.associateWith { name ->
            val a = t.optJSONArray(name) ?: JSONArray()
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        }
        return Parsed(root.optString("appVersion"), root.optInt("dbVersion"), root.optLong("createdAt"), tables, decodePrefs(root.optJSONObject("prefs")))
    }

    fun summary(p: Parsed): String = labels.entries.filter { p.count(it.key) > 0 }.joinToString("\n") { "${it.value} ${p.count(it.key)}" }
        .ifEmpty { "ไม่มีข้อมูลในไฟล์" }

    // ---- restore ----
    data class Result(val added: Map<String, Int>) {
        fun text() = labels.entries.mapNotNull { e -> added[e.key]?.takeIf { it > 0 }?.let { "${e.value} $it" } }.joinToString(" · ")
            .ifEmpty { "ไม่มีข้อมูลใหม่" }
    }

    private fun columns(sql: BackupSql, table: String): Set<String> =
        sql.query("PRAGMA table_info($table)").mapNotNull { it["name"] as? String }.toSet()

    private fun value(o: JSONObject, k: String): Any? = when (val v = o.opt(k)) {
        null, JSONObject.NULL -> null
        is Int -> v.toLong()
        is Boolean -> if (v) 1L else 0L
        is Number, is String -> v
        else -> v.toString()
    }

    /** INSERT OR IGNORE of the row's known columns, with [override] values; returns changed rows. */
    private fun insertRow(sql: BackupSql, table: String, cols: Set<String>, o: JSONObject, override: Map<String, Any?> = emptyMap(), verb: String = "INSERT OR IGNORE"): Int {
        val keys = (o.keys().asSequence().filter { it in cols && it !in override } + override.keys.filter { it in cols }).toList()
        if (keys.isEmpty()) return 0
        val args = keys.map { if (it in override) override[it] else value(o, it) }
        return runCatching { sql.exec("$verb INTO $table (${keys.joinToString(",")}) VALUES (${keys.joinToString(",") { "?" }})", args) }.getOrDefault(0)
    }

    /** One transaction: a failure leaves the data as it was. [replace] clears the tables first. */
    fun restore(sql: BackupSql, p: Parsed, replace: Boolean): Result = sql.transaction {
        val added = LinkedHashMap<String, Int>()
        if (replace) TABLES.reversed().forEach { sql.exec("DELETE FROM $it") }
        val simple = listOf("subs", "likes", "unavailable", "hidden_recs", "news_cat", "saved_playlists")
        for (t in simple) {
            val cols = columns(sql, t)
            added[t] = p.tables[t].orEmpty().sumOf { insertRow(sql, t, cols, it) }
        }
        // history: newer watch wins, watch_count = the larger one
        run {
            val cols = columns(sql, "history")
            var n = 0
            for (o in p.tables["history"].orEmpty()) {
                val url = o.optString("url")
                if (url.isEmpty()) continue
                if (insertRow(sql, "history", cols, o) > 0) { n++; continue }
                val at = o.optLong("watched_at")
                sql.exec("UPDATE history SET watch_count = MAX(watch_count, ?) WHERE url=?", listOf(o.optLong("watch_count", 1), url))
                val newer = o.keys().asSequence().filter { it in cols && it != "url" && it != "watch_count" }.toList()
                if (newer.isNotEmpty()) sql.exec("UPDATE history SET ${newer.joinToString(",") { "$it=?" }} WHERE url=? AND watched_at < ?",
                    newer.map { value(o, it) } + listOf(url, at))
            }
            added["history"] = n
        }
        // playlists by name (ดูภายหลัง = id 1), then their videos after the ones already there
        val plMap = HashMap<Long, Long>()
        run {
            if (replace) sql.exec("INSERT OR IGNORE INTO playlists (id, name, created) VALUES ($WATCH_LATER, 'ดูภายหลัง', 0)")
            var n = 0
            for (o in p.tables["playlists"].orEmpty()) {
                val id = o.optLong("id", -1); if (id < 0) continue
                val name = o.optString("name")
                val target = when {
                    id == WATCH_LATER -> WATCH_LATER
                    replace -> { sql.exec("INSERT OR IGNORE INTO playlists (id, name, created) VALUES (?, ?, ?)", listOf(id, name, o.optLong("created"))); n++; id }
                    else -> (sql.query("SELECT id FROM playlists WHERE name=? AND id<>$WATCH_LATER ORDER BY id LIMIT 1", listOf(name)).firstOrNull()?.get("id") as? Long)
                        ?: sql.insert("INSERT INTO playlists (name, created) VALUES (?, ?)", listOf(name, o.optLong("created"))).also { n++ }
                }
                plMap[id] = target
            }
            added["playlists"] = n
            val cols = columns(sql, "playlist_items")
            val offset = HashMap<Long, Long>()
            added["playlist_items"] = p.tables["playlist_items"].orEmpty().sumOf { o ->
                val target = plMap[o.optLong("playlist_id", -1)] ?: return@sumOf 0
                val base = if (replace) 0L else offset.getOrPut(target) {
                    (sql.query("SELECT COALESCE(MAX(pos), 0) AS m FROM playlist_items WHERE playlist_id=?", listOf(target)).firstOrNull()?.get("m") as? Long) ?: 0L
                }
                val ov = HashMap<String, Any?>().apply { put("playlist_id", target); if (o.has("pos")) put("pos", base + o.optLong("pos")) }
                insertRow(sql, "playlist_items", cols, o, ov)
            }
        }
        // subscription groups by name
        run {
            val gMap = HashMap<Long, Long>()
            var n = 0
            for (o in p.tables["sub_groups"].orEmpty()) {
                val id = o.optLong("id", -1); if (id < 0) continue
                val name = o.optString("name")
                gMap[id] = if (replace) { sql.exec("INSERT OR IGNORE INTO sub_groups (id, name, created) VALUES (?, ?, ?)", listOf(id, name, o.optLong("created"))); n++; id }
                else (sql.query("SELECT id FROM sub_groups WHERE name=? ORDER BY id LIMIT 1", listOf(name)).firstOrNull()?.get("id") as? Long)
                    ?: sql.insert("INSERT INTO sub_groups (name, created) VALUES (?, ?)", listOf(name, o.optLong("created"))).also { n++ }
            }
            added["sub_groups"] = n
            val cols = columns(sql, "sub_group_members")
            added["sub_group_members"] = p.tables["sub_group_members"].orEmpty().sumOf { o ->
                val g = gMap[o.optLong("group_id", -1)] ?: return@sumOf 0
                insertRow(sql, "sub_group_members", cols, o, mapOf("group_id" to g))
            }
        }
        Result(added)
    }

    /** Settings from the file: replace = the file wins; merge = only keys this phone does not have yet. */
    fun prefsToApply(file: Map<String, Any>, current: Set<String>, replace: Boolean): Map<String, Any> =
        if (replace) file else file.filterKeys { it !in current }
}
