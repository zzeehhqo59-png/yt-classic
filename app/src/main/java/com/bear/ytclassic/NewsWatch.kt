package com.bear.ytclassic

import org.schabi.newpipe.extractor.stream.StreamInfo

/** Watch-side news checks (6.3.8) that need the opened video's stream info. */
object NewsWatch {
    fun isNewsStream(info: StreamInfo): Boolean =
        NewsChannels.isOfficial(info.uploaderUrl) || NewsCategory.isNewsCategory(runCatching { info.category }.getOrNull())

    /** Related videos for the watch list and autoplay; the user's queue is never passed through here. */
    fun related(info: StreamInfo): List<VideoItem> {
        val list = info.relatedItems?.videosOnly().orEmpty()
        return if (NewsPrefs.autoplay) News.relatedFor(list, isNewsStream(info)) else list
    }
}
