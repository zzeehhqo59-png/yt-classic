package com.bear.ytclassic

import android.content.Context
import org.json.JSONArray

/**
 * Official news channels (6.3.8): the verified list bundled as assets/news-channels.json
 * (channel ids read from YouTube, outlet-linked). No name guessing. Loaded once on IO at app start;
 * until then nothing counts as official.
 */
object NewsChannels {
    const val ASSET = "news-channels.json"
    @Volatile private var keys: Set<String> = emptySet()

    /** [ChannelOwner.key] forms of every listed channel: the UC id and the lowercase @handle. */
    fun parse(json: String): Set<String> {
        val arr = JSONArray(json)
        val out = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            o.optString("channelId").takeIf { it.isNotBlank() }?.let { out += it.trim() }
            o.optString("handle").takeIf { it.startsWith("@") }?.let { out += it.trim().lowercase() }
        }
        return out
    }

    fun load(c: Context) {
        if (keys.isNotEmpty()) return
        keys = runCatching { parse(c.assets.open(ASSET).bufferedReader().use { it.readText() }) }.getOrDefault(emptySet())
    }

    internal fun setForTest(k: Set<String>) { keys = k }

    fun isOfficial(channelUrl: String?): Boolean {
        val k = ChannelOwner.key(channelUrl) ?: return false
        return k in keys
    }
}
