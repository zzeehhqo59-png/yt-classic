package com.bear.ytclassic

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

/** 6.3.9 groups of subscribed channels (tables sub_groups / sub_group_members, keyed by subs.url). */
object SubGroups {
    const val DDL_GROUPS = "CREATE TABLE IF NOT EXISTS sub_groups (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, created INTEGER NOT NULL)"
    const val DDL_MEMBERS = "CREATE TABLE IF NOT EXISTS sub_group_members (group_id INTEGER NOT NULL, channel_url TEXT NOT NULL, PRIMARY KEY(group_id, channel_url))"

    data class Group(val id: Long, val name: String)

    @Volatile var version = 0L
        private set
    fun changedOutside() { version++ }

    fun all(): List<Group> = Db.r.rawQuery("SELECT id, name FROM sub_groups ORDER BY id", null).use { c ->
        buildList { while (c.moveToNext()) add(Group(c.getLong(0), c.getString(1))) }
    }

    fun create(name: String): Long =
        Db.w.insert("sub_groups", null, ContentValues().apply { put("name", name.trim()); put("created", System.currentTimeMillis()) }).also { version++ }

    fun rename(id: Long, name: String) { Db.w.update("sub_groups", ContentValues().apply { put("name", name.trim()) }, "id=?", arrayOf("$id")); version++ }

    /** Deleting a group never unsubscribes anyone. */
    fun delete(id: Long) {
        Db.w.delete("sub_group_members", "group_id=?", arrayOf("$id")); Db.w.delete("sub_groups", "id=?", arrayOf("$id")); version++
    }

    fun members(id: Long): Set<String> = Db.r.rawQuery("SELECT channel_url FROM sub_group_members WHERE group_id=?", arrayOf("$id")).use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) }
    }

    fun groupsOf(channelUrl: String): Set<Long> =
        Db.r.rawQuery("SELECT group_id FROM sub_group_members WHERE channel_url=?", arrayOf(Subs.normalize(channelUrl))).use { c ->
            buildSet { while (c.moveToNext()) add(c.getLong(0)) }
        }

    fun setGroupsOf(channelUrl: String, ids: Set<Long>) {
        val url = Subs.normalize(channelUrl)
        val db = Db.w
        db.beginTransaction()
        try {
            db.delete("sub_group_members", "channel_url=?", arrayOf(url))
            ids.forEach { db.insertWithOnConflict("sub_group_members", null, ContentValues().apply { put("group_id", it); put("channel_url", url) }, SQLiteDatabase.CONFLICT_IGNORE) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        version++
    }

    /** Called when a channel is unsubscribed. */
    fun removeChannel(channelUrl: String) { Db.w.delete("sub_group_members", "channel_url=?", arrayOf(Subs.normalize(channelUrl))); version++ }
}

/** Pure filtering of the cached Subs feed by a group (no extra network). Null group = everything, untouched. */
object SubGroupFilter {
    fun keys(memberUrls: Set<String>): Set<String> = memberUrls.mapNotNull { ChannelOwner.key(it) }.toSet()

    fun feed(items: List<VideoItem>, memberKeys: Set<String>?): List<VideoItem> =
        if (memberKeys == null) items else items.filter { ChannelOwner.key(it.channelUrl) in memberKeys }

    fun channels(subs: List<Channel>, memberKeys: Set<String>?): List<Channel> =
        if (memberKeys == null) subs else subs.filter { ChannelOwner.key(it.url) in memberKeys }
}
