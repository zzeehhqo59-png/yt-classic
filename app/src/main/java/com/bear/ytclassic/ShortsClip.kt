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

    fun qualityMenuLabel(userPicked: Boolean, height: Int): String {
        val p = if (height > 0) "${height}p" else ""
        return if (!userPicked && p.isNotEmpty()) "อัตโนมัติ ($p)" else p.ifEmpty { "อัตโนมัติ" }
    }

    fun qualityChoices(heights: List<Int>, autoIndex: Int): List<QualityChoice> {
        if (heights.isEmpty()) return emptyList()
        val autoH = heights.getOrNull(autoIndex)?.takeIf { it > 0 }
        val out = ArrayList<QualityChoice>(heights.size + 1)
        out += QualityChoice("อัตโนมัติ" + (autoH?.let { " (${it}p)" } ?: ""), index = -1)
        heights.forEachIndexed { i, h ->
            if (h > 0) out += QualityChoice("${h}p", index = i)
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
