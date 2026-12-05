package com.bear.ytclassic

import java.util.concurrent.ConcurrentHashMap

/**
 * YouTube category of videos the user opened (6.3.8), table news_cat (DB v9). Written only from the
 * stream info the player already fetched (never an extra request). A channel that is NOT on the official
 * list counts as amateur news once [ROLLUP_MIN] of its opened videos were "News & Politics" and none was not.
 */
object NewsCategory {
    const val NEWS = "News & Politics"
    const val ROLLUP_MIN = 2
    private const val KEEP_MS = 180L * 86_400_000L

    fun ddl() = "CREATE TABLE IF NOT EXISTS news_cat (url TEXT PRIMARY KEY, news INTEGER NOT NULL, channel_key TEXT, at INTEGER NOT NULL)"
    const val UPSERT = "INSERT OR REPLACE INTO news_cat (url, news, channel_key, at) VALUES (?, ?, ?, ?)"
    const val SELECT = "SELECT url, news, channel_key FROM news_cat"
    const val PRUNE = "DELETE FROM news_cat WHERE at < ?"

    fun isNewsCategory(category: String?): Boolean = category?.trim().equals(NEWS, ignoreCase = true)

    private data class Seen(val channelKey: String?, val news: Boolean)
    private val seen = ConcurrentHashMap<String, Seen>()
    /** channel key -> [news count, other count] */
    private val perChannel = ConcurrentHashMap<String, IntArray>()

    fun isNewsVideo(url: String): Boolean = seen[url]?.news == true

    fun isAmateurChannel(channelKey: String?): Boolean {
        val k = channelKey ?: return false
        val c = perChannel[k] ?: return false
        return c[0] >= ROLLUP_MIN && c[1] == 0
    }

    /** In-memory update (re-opening the same video replaces its old vote). */
    @Synchronized fun remember(url: String, channelKey: String?, news: Boolean) {
        val old = seen.put(url, Seen(channelKey, news))
        old?.channelKey?.let { k -> perChannel[k]?.let { it[if (old.news) 0 else 1]-- } }
        channelKey?.let { k -> perChannel.getOrPut(k) { IntArray(2) }[if (news) 0 else 1]++ }
    }

    @Synchronized internal fun clearForTest() { seen.clear(); perChannel.clear() }

    /** Call on IO, after a video was opened and its stream info read. */
    fun record(url: String, channelUrl: String?, category: String?) {
        val key = ChannelOwner.key(channelUrl)
        val news = isNewsCategory(category)
        remember(url, key, news)
        runCatching { Db.w.execSQL(UPSERT, arrayOf<Any?>(url, if (news) 1 else 0, key, System.currentTimeMillis())) }
    }

    /** Load stored categories (app start, IO); rows older than 180 days are dropped. */
    fun warm(now: Long = System.currentTimeMillis()) {
        Db.w.execSQL(PRUNE, arrayOf<Any?>(now - KEEP_MS))
        Db.r.rawQuery(SELECT, null).use { c -> while (c.moveToNext()) remember(c.getString(0), c.getString(2), c.getInt(1) == 1) }
    }
}
