package com.bear.ytclassic

/**
 * Pure news rules (6.3.8). Official = on [NewsChannels]; amateur = not official but its category was seen
 * as news ([NewsCategory]). Callers check the [NewsPrefs] switch before using a rule.
 */
object News {
    private const val DAY_MS = 86_400_000L
    const val MAX_AGE_MS = 2 * DAY_MS
    const val SHORTS_UNDATED_KEEP = 3
    const val SEARCH_MIN_OFFICIAL = 3

    fun isOfficial(v: VideoItem): Boolean = NewsChannels.isOfficial(v.channelUrl)

    fun isAmateur(v: VideoItem): Boolean =
        !isOfficial(v) && (NewsCategory.isNewsVideo(v.url) || NewsCategory.isAmateurChannel(ChannelOwner.key(v.channelUrl)))

    fun isNews(v: VideoItem): Boolean = isOfficial(v) || isAmateur(v)

    /** Home: official news older than 2 days, or with no upload time, is not recommended. Live is current. */
    fun tooOldForHome(v: VideoItem, now: Long): Boolean =
        v.kind == 0 && !v.live && isOfficial(v) && (v.uploadedMs <= 0 || now - v.uploadedMs > MAX_AGE_MS)

    /** Amateur news moves to the end (order kept), never removed. */
    fun demoteAmateur(list: List<VideoItem>): List<VideoItem> {
        val (rest, amateur) = list.partition { !isAmateur(it) }
        return rest + amateur
    }

    /** Search page: with at least [SEARCH_MIN_OFFICIAL] official videos/channels, those go first (order kept). */
    fun floatOfficial(page: List<VideoItem>): List<VideoItem> {
        val official = page.filter { it.kind != 2 && isOfficial(it) }
        if (official.size < SEARCH_MIN_OFFICIAL) return page
        return official + page.filterNot { it.kind != 2 && isOfficial(it) }
    }

    /** Related / autoplay: when the current video is not news, news is left out. */
    fun relatedFor(list: List<VideoItem>, currentIsNews: Boolean): List<VideoItem> =
        if (currentIsNews) list else list.filterNot { isNews(it) }

    /**
     * Shorts of an official news channel: dated clips older than 2 days dropped; undated clips only the
     * first [SHORTS_UNDATED_KEEP] per channel ([undatedSoFar] carries the count across pages).
     * Returns the kept clips and the new undated count.
     */
    fun shortsKeep(apply: Boolean, page: List<VideoItem>, now: Long, undatedSoFar: Int): Pair<List<VideoItem>, Int> {
        if (!apply) return page to undatedSoFar
        var undated = undatedSoFar
        val out = page.filter { v ->
            if (v.uploadedMs > 0) now - v.uploadedMs <= MAX_AGE_MS
            else if (undated < SHORTS_UNDATED_KEEP) { undated++; true } else false
        }
        return out to undated
    }
}
