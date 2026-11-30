package com.bear.ytclassic

import androidx.core.text.HtmlCompat
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Pure Shorts chrome helpers: handles, counts, quality labels, description. */
object ShortsClip {
    private val handleInUrl = Regex("""(?:youtube\.com|youtu\.be)/@([^/?#]+)""", RegexOption.IGNORE_CASE)

    fun handle(channel: String, channelUrl: String?): String {
        val fromUrl = channelUrl?.let { handleInUrl.find(it)?.groupValues?.get(1) }
        val raw = (fromUrl ?: channel).trim().removePrefix("@")
        return if (raw.isEmpty()) "" else "@$raw"
    }

    fun countLabel(n: Long): String = if (n <= 0) "" else Fmt.shortNum(n)

    /**
     * A height that can be shown in the UI. [Playback.AUTO] (Int.MAX_VALUE) and 0
     * are sentinels in the quality list, not real pixel heights.
     */
    fun displayedHeight(height: Int): Int? = height.takeIf { it in 1..4320 }

    fun qualityMenuLabel(userPicked: Boolean, height: Int): String {
        val p = displayedHeight(height)?.let { "${it}p" }.orEmpty()
        return if (!userPicked) {
            if (p.isNotEmpty()) "อัตโนมัติ ($p)" else "อัตโนมัติ"
        } else p.ifEmpty { "อัตโนมัติ" }
    }

    fun qualityChoices(heights: List<Int>, autoIndex: Int, playingHeight: Int = 0): List<QualityChoice> {
        if (heights.isEmpty()) return emptyList()
        val autoH = displayedHeight(playingHeight) ?: displayedHeight(heights.getOrNull(autoIndex) ?: 0)
        val out = ArrayList<QualityChoice>(heights.size + 1)
        out += QualityChoice("อัตโนมัติ" + (autoH?.let { " (${it}p)" } ?: ""), index = -1)
        val seen = HashSet<String>()
        heights.forEachIndexed { i, h ->
            val p = displayedHeight(h) ?: return@forEachIndexed
            val label = "${p}p"
            if (seen.add(label)) out += QualityChoice(label, index = i)
        }
        return out
    }

    fun descriptionOf(info: StreamInfo?): CharSequence {
        val d = info?.description ?: return ""
        val raw = d.content().orEmpty()
        if (raw.isBlank()) return ""
        return if (d.type() == Description.Type.HTML)
            HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_LEGACY).trim()
        else raw
    }

    data class QualityChoice(val label: String, val index: Int)
}
