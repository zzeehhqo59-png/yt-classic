package com.bear.ytclassic

import org.json.JSONArray
import org.json.JSONObject

/**
 * Last successful Shorts discover batch, kept on the device so the tab
 * can start playing immediately on the next open.
 */
object ShortsSaved {
    /** v2 (6.0.30): v1 batches could carry another channel's avatar / name. */
    const val KEY = "shorts_discover_batch_v2"
    private const val OLD_KEY = "shorts_discover_batch"
    const val CAP = 32

    fun encode(items: List<VideoItem>): String {
        val a = JSONArray()
        for (v in items.take(CAP)) {
            if (v.url.isEmpty()) continue
            a.put(JSONObject().apply {
                put("url", v.url)
                put("title", v.title)
                put("channel", v.channel)
                put("channelUrl", v.channelUrl ?: "")
                put("thumb", v.thumb ?: "")
                put("avatar", v.avatar ?: "")
                put("durationSec", v.durationSec)
                put("views", v.views)
                put("age", v.age)
                put("uploadedMs", v.uploadedMs)
            })
        }
        return a.toString()
    }

    fun decode(json: String): List<VideoItem> {
        if (json.isBlank()) return emptyList()
        val a = JSONArray(json)
        val out = ArrayList<VideoItem>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val url = o.optString("url")
            if (url.isEmpty()) continue
            out.add(
                VideoItem(
                    url = url,
                    title = o.optString("title"),
                    channel = o.optString("channel"),
                    channelUrl = o.optString("channelUrl").ifBlank { null },
                    thumb = o.optString("thumb").ifBlank { null },
                    avatar = o.optString("avatar").ifBlank { null },
                    durationSec = o.optLong("durationSec"),
                    views = o.optLong("views"),
                    age = o.optString("age"),
                    uploadedMs = o.optLong("uploadedMs"),
                    live = false,
                    upcoming = false,
                    members = false,
                    scheduledEpochMs = 0,
                    shortForm = true,
                ),
            )
        }
        return ShortsLogic.dedupe(out)
    }

    fun load(): List<VideoItem> = runCatching {
        if (Prefs.p.contains(OLD_KEY)) Prefs.p.edit().remove(OLD_KEY).apply()
        decode(Prefs.p.getString(KEY, "[]") ?: "[]")
    }.getOrDefault(emptyList())

    fun save(items: List<VideoItem>) {
        val keep = items.filter { it.url.isNotEmpty() && !ShortsSeen.contains(it.url) }
        runCatching { Prefs.p.edit().putString(KEY, encode(keep.take(CAP))).apply() }
    }

    fun merge(cached: List<VideoItem>, fresh: List<VideoItem>): List<VideoItem> {
        val out = LinkedHashMap<String, VideoItem>()
        for (v in fresh + cached) {
            val id = ShortsLogic.clipId(v.url)
            if (id.isEmpty() || ShortsSeen.contains(v.url) || id in out) continue
            out[id] = v
        }
        return out.values.take(CAP)
    }

    fun visible(items: List<VideoItem>, hiddenVideos: Set<String>, hiddenChannels: Set<String>): List<VideoItem> =
        ShortsSpread.spread(items.filter { ShortsMixer.allowed(it, hiddenVideos, hiddenChannels) && !ShortsSeen.contains(it.url) })
}
