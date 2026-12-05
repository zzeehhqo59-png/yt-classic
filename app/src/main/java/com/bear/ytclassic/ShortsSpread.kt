package com.bear.ytclassic

/**
 * Anti-streak for Shorts lists: never two clips from the same channel in a row
 * (by [Recommender.channelKey]). Order is kept as far as possible; clips that
 * would only fit next to their own channel are held back (dropped from this list).
 */
object ShortsSpread {
    /** Channel key, or null when the item carries no channel at all (never conflicts). */
    fun key(v: VideoItem): String? =
        if (v.channelUrl.isNullOrBlank() && v.channel.isBlank()) null else Recommender.channelKey(v)

    fun spread(
        items: List<VideoItem>,
        before: String? = null,
        after: String? = null,
        dropHeld: Boolean = true,
        keyOf: (VideoItem) -> String? = ::key,
    ): List<VideoItem> {
        val pending = ArrayList(items)
        val out = ArrayList<VideoItem>(items.size)
        var last = before
        while (pending.isNotEmpty()) {
            val i = pending.indexOfFirst { val k = keyOf(it); k == null || k != last }
            if (i < 0) break
            val v = pending.removeAt(i)
            out.add(v)
            last = keyOf(v)
        }
        if (after != null && out.isNotEmpty() && keyOf(out.last()) == after) pending.add(0, out.removeAt(out.lastIndex))
        if (!dropHeld) out += pending
        return out
    }

    /** Channel-tab items (lockup / reel) carry no uploader: stamp the channel we asked for (placeholder until StreamInfo). */
    fun stamp(v: VideoItem, channelUrl: String?, channelName: String?): VideoItem =
        if (!v.channelUrl.isNullOrBlank() || channelUrl.isNullOrBlank()) v
        else v.copy(channelUrl = channelUrl, channel = v.channel.ifBlank { channelName.orEmpty() })
}
