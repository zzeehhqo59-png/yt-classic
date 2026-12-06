package com.bear.ytclassic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 6.3.9 dislike estimate from Return YouTube Dislike (off by default; sends only the video id).
 * GET https://returnyoutubedislikeapi.com/votes?videoId=ID — limits 100/min, 10k/day; attribution in Settings › เกี่ยวกับ.
 */
object Ryd {
    const val API = "https://returnyoutubedislikeapi.com/votes?videoId="
    const val CREDIT = "ประมาณการ จาก Return YouTube Dislike"
    const val CACHE = 200
    const val BACKOFF_MS = 60_000L
    private val ID = Regex("[A-Za-z0-9_-]{11}")

    data class Votes(val likes: Long, val dislikes: Long, val rating: Double, val viewCount: Long)

    fun validId(id: String?) = id != null && ID.matches(id)

    /** null = not usable (bad JSON, deleted, or all zeros = RYD has no data for this video). */
    fun parse(json: String): Votes? = runCatching {
        val o = JSONObject(json)
        if (o.optBoolean("deleted", false)) return null
        val v = Votes(o.optLong("likes"), o.optLong("dislikes", -1), o.optDouble("rating", 0.0), o.optLong("viewCount"))
        if (v.dislikes < 0 || (v.likes == 0L && v.dislikes == 0L && v.viewCount == 0L)) null else v
    }.getOrNull()

    fun label(v: Votes) = "≈" + Fmt.shortNum(v.dislikes)

    /** Small LRU of answers (also "no data") + a pause after HTTP 429. Pure, so it is unit tested. */
    class Cache(private val cap: Int = CACHE) {
        private val map = object : LinkedHashMap<String, Votes?>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Votes?>?) = size > cap
        }
        var blockedUntil = 0L; private set
        @Synchronized fun has(id: String) = map.containsKey(id)
        @Synchronized fun get(id: String): Votes? = map[id]
        @Synchronized fun put(id: String, v: Votes?) { map[id] = v }
        @Synchronized fun size() = map.size
        fun canAsk(now: Long) = now >= blockedUntil
        fun tooMany(now: Long) { blockedUntil = now + BACKOFF_MS }
    }

    private val cache = Cache()
    private val client by lazy {
        DownloaderImpl.instance.client.newBuilder().callTimeout(4, TimeUnit.SECONDS).connectTimeout(4, TimeUnit.SECONDS).build()
    }

    suspend fun votes(videoUrl: String): Votes? {
        val id = LinkShare.videoId(videoUrl)
        if (!validId(id)) return null
        id!!
        if (cache.has(id)) return cache.get(id)
        if (!cache.canAsk(System.currentTimeMillis())) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                client.newCall(Request.Builder().url(API + id).header("Accept", "application/json").build()).execute().use { r ->
                    when {
                        r.code == 429 -> { cache.tooMany(System.currentTimeMillis()); null }
                        r.code == 400 || r.code == 404 -> { cache.put(id, null); null }
                        !r.isSuccessful -> null
                        else -> parse(r.body.string()).also { cache.put(id, it) }
                    }
                }
            }.getOrNull()
        }
    }
}
