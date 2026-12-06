package com.bear.ytclassic

import android.content.ContentValues

/** 6.3.9 YouTube playlists bookmarked into the คุณ page (a reference: url + name + cover, not a copy). */
object SavedPlaylists {
    const val DDL = "CREATE TABLE IF NOT EXISTS saved_playlists (url TEXT PRIMARY KEY, title TEXT, owner TEXT, thumb TEXT, count INTEGER NOT NULL DEFAULT -1, saved_at INTEGER NOT NULL)"

    data class Saved(val url: String, val title: String, val owner: String?, val thumb: String?, val count: Long, val savedAt: Long)

    @Volatile var version = 0L
        private set
    fun changedOutside() { version++ }

    fun key(url: String) = SharedLinkParser.canonicalPlaylist(url)

    fun all(): List<Saved> = Db.r.rawQuery("SELECT url, title, owner, thumb, count, saved_at FROM saved_playlists ORDER BY saved_at DESC", null).use { c ->
        buildList { while (c.moveToNext()) add(Saved(c.getString(0), c.getString(1).orEmpty(), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5))) }
    }

    fun isSaved(url: String): Boolean = Db.r.rawQuery("SELECT 1 FROM saved_playlists WHERE url=?", arrayOf(key(url))).use { it.moveToFirst() }

    private fun meta(title: String, owner: String?, thumb: String?, count: Long) = ContentValues().apply {
        put("title", title); put("owner", owner); put("thumb", thumb); put("count", count)
    }

    fun save(url: String, title: String, owner: String?, thumb: String?, count: Long) {
        val k = key(url)
        if (Db.w.update("saved_playlists", meta(title, owner, thumb, count), "url=?", arrayOf(k)) == 0) {
            Db.w.insert("saved_playlists", null, meta(title, owner, thumb, count).apply { put("url", k); put("saved_at", System.currentTimeMillis()) })
        }
        version++
    }

    /** Fresh name / count / cover after the playlist opened (only if it is saved). */
    fun refresh(url: String, title: String, owner: String?, thumb: String?, count: Long) {
        if (title.isBlank()) return
        if (Db.w.update("saved_playlists", meta(title, owner, thumb, count), "url=?", arrayOf(key(url))) > 0) version++
    }

    fun remove(url: String) { Db.w.delete("saved_playlists", "url=?", arrayOf(key(url))); version++ }
}
