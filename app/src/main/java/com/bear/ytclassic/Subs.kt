package com.bear.ytclassic

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList

data class Channel(val url: String, val name: String, val avatar: String?, val subscribers: Long = -1)

/** Local subscriptions (SQLite file ytclassic.db; the old NewPipe-fork database is newpipe.db and is never written). */
object Subs {
    private val helper get() = Db.helper
    /** Bumped on every change so screens know when to reload. */
    @Volatile var version = 0L
        private set

    /** 6.3.9: after a backup restore wrote the table directly. */
    fun changedOutside() { urls = null; version++ }

    /** Canonical https://www.youtube.com/channel/UC... form when possible. */
    fun normalize(url: String): String =
        runCatching { ServiceList.YouTube.channelLHFactory.fromUrl(url.trim()).url }.getOrDefault(url.trim())

    fun all(): List<Channel> = helper.readableDatabase
        .rawQuery("SELECT url,name,avatar,subscribers FROM subs ORDER BY name COLLATE NOCASE", null).use { c ->
            buildList { while (c.moveToNext()) add(Channel(c.getString(0), c.getString(1), c.getString(2), c.getLong(3))) }
        }

    fun count(): Int = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM subs", null).use { it.moveToFirst(); it.getInt(0) }

    /** Subscribed urls in memory (6.3.6b): rows call [isSubscribed] while binding, so no SQLite there after [warm]. */
    @Volatile private var urls: Set<String>? = null

    fun isSubscribed(url: String): Boolean = (urls ?: loadUrls()).contains(normalize(url))

    private fun loadUrls(): Set<String> = helper.readableDatabase.rawQuery("SELECT url FROM subs", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) }
    }.also { urls = it }

    /** Call on IO at start so the first [isSubscribed] on the main thread is a memory read. */
    fun warm() { if (urls == null) loadUrls() }

    /**
     * Stored @handle / custom url -> canonical /channel/UC… (needed for Shorts upload dates). One network
     * lookup per channel, then the subscription row is rewritten. Call on IO. Null if it cannot be resolved.
     */
    fun canonicalize(url: String): String? {
        if (ChannelDates.channelId(url) != null) return url
        val uc = runCatching { org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(ServiceList.YouTube, url).url }
            .getOrNull()?.let { normalize(it) }?.takeIf { ChannelDates.channelId(it) != null } ?: return null
        runCatching { replaceUrl(url, uc) }
        return uc
    }

    private fun replaceUrl(old: String, new: String) {
        val db = helper.writableDatabase
        val clash = db.rawQuery("SELECT 1 FROM subs WHERE url=?", arrayOf(new)).use { it.moveToFirst() }
        if (clash) db.delete("subs", "url=?", arrayOf(old))
        else db.update("subs", ContentValues().apply { put("url", new) }, "url=?", arrayOf(old))
        urls = null
        version++
    }

    /** @return true if newly added */
    fun add(ch: Channel): Boolean {
        val v = ContentValues().apply {
            put("url", normalize(ch.url)); put("name", ch.name); put("avatar", ch.avatar)
            put("subscribers", ch.subscribers); put("added", System.currentTimeMillis())
        }
        val ok = helper.writableDatabase.insertWithOnConflict("subs", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L
        if (ok) { urls = urls?.plus(normalize(ch.url)); version++ }
        return ok
    }

    fun update(ch: Channel) {
        val v = ContentValues().apply {
            put("name", ch.name); ch.avatar?.let { put("avatar", it) }; if (ch.subscribers >= 0) put("subscribers", ch.subscribers)
        }
        helper.writableDatabase.update("subs", v, "url=?", arrayOf(normalize(ch.url)))
    }

    fun remove(url: String) {
        helper.writableDatabase.delete("subs", "url=?", arrayOf(normalize(url)))
        runCatching { SubGroups.removeChannel(url) }
        urls = urls?.minus(normalize(url))
        version++
    }

    data class ImportResult(val added: Int, val existing: Int, val total: Int)

    private fun addAll(list: List<Channel>): ImportResult {
        var added = 0
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            list.forEach { if (add(it)) added++ }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return ImportResult(added, list.size - added, list.size)
    }

    /** One-time import from the old YT Classic (NewPipe fork) database left in this app's data dir. */
    suspend fun importOldAppOnce(c: Context): Int? = withContext(Dispatchers.IO) {
        val prefs = c.getSharedPreferences("ytc", Context.MODE_PRIVATE)
        if (prefs.getBoolean("old_db_checked", false)) return@withContext null
        val f = c.getDatabasePath("newpipe.db")
        var result: Int? = null
        if (f.exists()) {
            runCatching {
                SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    db.rawQuery("SELECT url,name,avatar_url FROM subscriptions WHERE service_id=0", null).use { cur ->
                        val list = buildList { while (cur.moveToNext()) add(Channel(cur.getString(0), cur.getString(1) ?: "", cur.getString(2))) }
                        result = addAll(list.filter { it.url.isNotBlank() }).added
                    }
                }
            }
        }
        prefs.edit().putBoolean("old_db_checked", true).apply()
        result
    }

    /** NewPipe subscriptions export (JSON), YouTube Takeout subscriptions.csv, or the whole Takeout .zip (6.3.9). */
    suspend fun importFile(c: Context, uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val stream = c.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("cannot open file")
        val list = SubsFormat.parseBytes(stream.use { it.readBytes() })
        if (list.isEmpty()) throw IllegalArgumentException("no channels")
        addAll(list)
    }

    /** Writes every subscription as a NewPipe JSON export (readable by [importFile] and by NewPipe). @return channel count */
    suspend fun exportFile(c: Context, uri: Uri): Int = withContext(Dispatchers.IO) {
        val list = all()
        val stream = c.contentResolver.openOutputStream(uri, "wt") ?: throw IllegalArgumentException("cannot open file")
        stream.use { it.write(SubsFormat.toNewPipeJson(list).toByteArray(Charsets.UTF_8)) }
        list.size
    }
}
