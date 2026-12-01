package com.bear.ytclassic

import com.google.android.exoplayer2.text.Cue

/**
 * Caption preference math. Android styling is applied through [CaptionsApply]
 * using ExoPlayer 2.19.1 [com.google.android.exoplayer2.ui.CaptionStyleCompat]
 * and [com.google.android.exoplayer2.ui.SubtitleView] (edge type ints match that API).
 * Cue line/position is overwritten by [reposition] so the user placement wins over the stream.
 */
object Captions {
    const val SIZE_SMALL = 0
    const val SIZE_NORMAL = 1
    const val SIZE_LARGE = 2
    val sizeNames = arrayOf("เล็ก", "ปกติ", "ใหญ่")

    const val BG_OPAQUE = 0
    const val BG_SEMI = 1
    const val BG_TRANSPARENT = 2
    val bgNames = arrayOf("ทึบ", "กึ่งโปร่งแสง", "โปร่งใส")

    const val POS_LEFT = 0
    const val POS_CENTER = 1
    const val POS_RIGHT = 2
    /** Bottom-center; mid-screen placement was removed. */
    const val POS_BOTTOM = POS_CENTER
    val posNames = arrayOf("ด้านล่างซ้าย", "ด้านล่างกลางจอ", "ด้านล่างขวา")

    /** Matches CaptionStyleCompat.EDGE_TYPE_NONE / EDGE_TYPE_OUTLINE. */
    const val EDGE_NONE = 0
    const val EDGE_OUTLINE = 1

    /** Matches SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION. */
    const val DEFAULT_BOTTOM_PAD = 0.08f

    data class Track(val language: String?, val label: String, val auto: Boolean)

    data class StyleSpec(
        val foreground: Int,
        val background: Int,
        val window: Int,
        val edgeType: Int,
        val edgeColor: Int,
    )

    fun fontSp(size: Int): Float = when (size) {
        SIZE_SMALL -> 14f
        SIZE_LARGE -> 28f
        else -> 20f
    }

    fun styleSpec(bg: Int): StyleSpec {
        val background = when (bg) {
            BG_OPAQUE -> 0xFF000000.toInt()
            BG_TRANSPARENT -> 0x00000000
            else -> 0x99000000.toInt()
        }
        val outline = bg == BG_TRANSPARENT
        return StyleSpec(
            foreground = 0xFFFFFFFF.toInt(),
            background = background,
            window = 0x00000000,
            edgeType = if (outline) EDGE_OUTLINE else EDGE_NONE,
            edgeColor = if (outline) 0xFF000000.toInt() else 0x00000000,
        )
    }

    fun bottomPad(pos: Int): Float = DEFAULT_BOTTOM_PAD

    /** Legacy pad helper; placement is applied by rewriting cues, not view padding. */
    fun leftPadFraction(pos: Int): Float = 0f

    fun normalizePos(pos: Int): Int = when (pos) {
        POS_LEFT, POS_RIGHT -> pos
        else -> POS_CENTER
    }

    fun bgSummary(bg: Int): String = when (bg) {
        BG_TRANSPARENT -> "โปร่งใส · เส้นขอบดำ"
        else -> bgNames.getOrElse(bg) { bgNames[BG_SEMI] }
    }

    fun langMatches(lang: String?, pref: String): Boolean {
        if (lang.isNullOrBlank() || pref.isBlank()) return false
        val a = lang.lowercase().replace('_', '-')
        val b = pref.lowercase().replace('_', '-')
        return a == b || a.startsWith("$b-") || b.startsWith("$a-")
    }

    fun pick(tracks: List<Track>, enabled: Boolean, preferredLang: String?): Track? {
        if (!enabled || tracks.isEmpty()) return null
        val pref = preferredLang?.trim().orEmpty()
        if (pref.isNotEmpty()) {
            val hit = tracks.firstOrNull { langMatches(it.language, pref) && !it.auto }
                ?: tracks.firstOrNull { langMatches(it.language, pref) }
            if (hit != null) return hit
        }
        return tracks.firstOrNull { it.language?.let { langMatches(it, "th") } == true && !it.auto }
            ?: tracks.firstOrNull { it.language?.let { langMatches(it, "th") } == true }
            ?: tracks.firstOrNull { !it.auto }
            ?: tracks.first()
    }

    fun displayLanguage(tag: String?): String {
        if (tag.isNullOrBlank()) return "อัตโนมัติ"
        val name = runCatching { java.util.Locale.forLanguageTag(tag).getDisplayName(java.util.Locale("th")) }.getOrNull()
        return name?.takeIf { it.isNotBlank() && !it.equals(tag, ignoreCase = true) } ?: tag
    }

    /** Vertical/horizontal placement for [reposition], using ExoPlayer 2.19.1 Cue constants. */
    data class Placement(
        val line: Float,
        val lineType: Int,
        val lineAnchor: Int,
        val position: Float,
        val positionAnchor: Int,
        /** Cue box width as a fraction of the view; shrink so stream size=1 does not stay full-width. */
        val size: Float,
    )

    fun placement(pos: Int): Placement = when (normalizePos(pos)) {
        POS_LEFT -> Placement(0.92f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_END, 0.02f, Cue.ANCHOR_TYPE_START, 0.44f)
        POS_RIGHT -> Placement(0.92f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_END, 0.98f, Cue.ANCHOR_TYPE_END, 0.44f)
        else -> Placement(0.92f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_END, 0.5f, Cue.ANCHOR_TYPE_MIDDLE, 0.86f)
    }

    /** Rebuilds a cue so [pos] is applied even when the stream set its own line/position/size. */
    fun reposition(cue: Cue, pos: Int): Cue {
        val p = placement(pos)
        return cue.buildUpon()
            .setLine(p.line, p.lineType)
            .setLineAnchor(p.lineAnchor)
            .setPosition(p.position)
            .setPositionAnchor(p.positionAnchor)
            .setSize(p.size)
            .build()
    }

}
