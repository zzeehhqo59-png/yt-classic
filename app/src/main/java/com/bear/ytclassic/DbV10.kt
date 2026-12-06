package com.bear.ytclassic

/** DB v10 (6.3.9) as plain SQL, so the migration is tested on real SQLite (Features639Test). */
object DbV10 {
    const val ADD_POS = "ALTER TABLE playlist_items ADD COLUMN pos INTEGER NOT NULL DEFAULT 0"

    /** ดูภายหลัง (id 1) was shown newest first, other playlists oldest first: pos 1..n keeps exactly that order. */
    const val BACKFILL_WATCH_LATER = "UPDATE playlist_items SET pos = 1 + (SELECT COUNT(*) FROM playlist_items b " +
        "WHERE b.playlist_id = playlist_items.playlist_id AND (b.added > playlist_items.added OR (b.added = playlist_items.added AND b.url < playlist_items.url))) " +
        "WHERE playlist_id = 1"
    const val BACKFILL_OTHERS = "UPDATE playlist_items SET pos = 1 + (SELECT COUNT(*) FROM playlist_items b " +
        "WHERE b.playlist_id = playlist_items.playlist_id AND (b.added < playlist_items.added OR (b.added = playlist_items.added AND b.url < playlist_items.url))) " +
        "WHERE playlist_id <> 1"

    fun statements() = listOf(ADD_POS, BACKFILL_WATCH_LATER, BACKFILL_OTHERS, SavedPlaylists.DDL, SubGroups.DDL_GROUPS, SubGroups.DDL_MEMBERS)
}

/** Order of local playlists (6.3.9 drag-reorder). */
object PlaylistOrder {
    const val ORDER = "ORDER BY pos, added"
    /** New videos: on top of ดูภายหลัง (as before), at the end of other playlists. */
    fun nextPosSql(watchLater: Boolean) =
        if (watchLater) "SELECT COALESCE(MIN(pos), 1) - 1 FROM playlist_items WHERE playlist_id=?"
        else "SELECT COALESCE(MAX(pos), 0) + 1 FROM playlist_items WHERE playlist_id=?"
    const val SET_POS = "UPDATE playlist_items SET pos=? WHERE playlist_id=? AND url=?"

    /** Moves one row in a list (pure; the drag handle calls this on every step). */
    fun <T> move(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        val m = list.toMutableList(); m.add(to, m.removeAt(from)); return m
    }

    /** Writes the new order as pos 1..n in one transaction. */
    fun save(id: Long, urls: List<String>) {
        val db = Db.w
        db.beginTransaction()
        try {
            db.compileStatement(SET_POS).use { st ->
                urls.forEachIndexed { i, u -> st.clearBindings(); st.bindLong(1, i + 1L); st.bindLong(2, id); st.bindString(3, u); st.executeUpdateDelete() }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}
