package com.bear.ytclassic

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [BackupSql] on the app database. */
class AndroidBackupSql(private val db: SQLiteDatabase) : BackupSql {
    private fun strs(args: List<Any?>) = args.map { it?.toString() }.toTypedArray()

    override fun query(sql: String, args: List<Any?>): List<Map<String, Any?>> = db.rawQuery(sql, strs(args)).use { c ->
        buildList {
            while (c.moveToNext()) add((0 until c.columnCount).associate { i ->
                c.getColumnName(i) to when (c.getType(i)) {
                    Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                    Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                    Cursor.FIELD_TYPE_STRING -> c.getString(i)
                    Cursor.FIELD_TYPE_BLOB -> c.getBlob(i)
                    else -> null
                }
            })
        }
    }

    private fun bind(st: android.database.sqlite.SQLiteStatement, args: List<Any?>) = args.forEachIndexed { i, v ->
        when (v) {
            null -> st.bindNull(i + 1)
            is Long -> st.bindLong(i + 1, v)
            is Int -> st.bindLong(i + 1, v.toLong())
            is Double -> st.bindDouble(i + 1, v)
            is Float -> st.bindDouble(i + 1, v.toDouble())
            is ByteArray -> st.bindBlob(i + 1, v)
            else -> st.bindString(i + 1, v.toString())
        }
    }

    override fun exec(sql: String, args: List<Any?>): Int = db.compileStatement(sql).use { st -> bind(st, args); st.executeUpdateDelete() }
    override fun insert(sql: String, args: List<Any?>): Long = db.compileStatement(sql).use { st -> bind(st, args); st.executeInsert() }
    override fun <T> transaction(block: () -> T): T {
        db.beginTransaction()
        try { val r = block(); db.setTransactionSuccessful(); return r } finally { db.endTransaction() }
    }
}

/** 6.3.9 สำรองข้อมูลทั้งหมด / กู้คืนจากไฟล์สำรอง (SAF files, off the main thread). */
object BackupIo {
    private const val MAX_BYTES = 64L * 1024 * 1024

    private fun appVersion(c: Context) = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull().orEmpty()

    /** @return a short "what was saved" line. */
    suspend fun export(c: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val json = BackupCore.export(AndroidBackupSql(Db.r), appVersion(c), Db.VERSION, Prefs.p.all, System.currentTimeMillis())
        val out = c.contentResolver.openOutputStream(uri, "wt") ?: throw IllegalArgumentException("cannot open file")
        out.use { it.write(json.toString().toByteArray(Charsets.UTF_8)) }
        val t = json.getJSONObject("tables")
        "สำรองแล้ว: ช่อง ${t.getJSONArray("subs").length()} · ประวัติ ${t.getJSONArray("history").length()} · เพลย์ลิสต์ ${t.getJSONArray("playlists").length()}"
    }

    suspend fun read(c: Context, uri: Uri): BackupCore.Parsed = withContext(Dispatchers.IO) {
        val input = c.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("cannot open file")
        val bytes = input.use { s ->
            val buf = java.io.ByteArrayOutputStream(); val b = ByteArray(64 * 1024); var total = 0L
            while (true) { val n = s.read(b); if (n < 0) break; total += n; if (total > MAX_BYTES) throw BackupCore.NotBackup("ไฟล์ใหญ่เกินไป"); buf.write(b, 0, n) }
            buf.toByteArray()
        }
        BackupCore.parse(bytes.toString(Charsets.UTF_8))
    }

    suspend fun restore(p: BackupCore.Parsed, replace: Boolean): BackupCore.Result = withContext(Dispatchers.IO) {
        val r = BackupCore.restore(AndroidBackupSql(Db.w), p, replace)
        val prefs = BackupCore.prefsToApply(p.prefs, Prefs.p.all.keys, replace)
        val e = Prefs.p.edit()
        prefs.forEach { (k, v) ->
            when (v) {
                is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is Long -> e.putLong(k, v)
                is Float -> e.putFloat(k, v); is String -> e.putString(k, v)
                is Set<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
            }
        }
        e.commit()
        Subs.changedOutside(); History.changedOutside(); Likes.changedOutside()
        SavedPlaylists.changedOutside(); SubGroups.changedOutside()
        runCatching { Recommender.invalidate() }
        r
    }
}
