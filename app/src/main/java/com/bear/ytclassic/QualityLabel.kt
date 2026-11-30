package com.bear.ytclassic

/**
 * Conventional "Xp" quality number: the shorter side of the frame.
 * Portrait 480×854 and landscape 854×480 are both 480p.
 */
object QualityLabel {
    const val MAX = 4320

    fun pixels(width: Int, height: Int): Int {
        val w = width.takeIf { it in 1..MAX }
        val h = height.takeIf { it in 1..MAX }
        return when {
            w != null && h != null -> minOf(w, h)
            h != null -> h
            w != null -> w
            else -> 0
        }
    }

    fun text(width: Int, height: Int, fps: Int = 0): String {
        val p = pixels(width, height)
        if (p <= 0) return ""
        return "${p}p" + if (fps > 30) "$fps" else ""
    }
}
