package com.bear.ytclassic

/**
 * Pure double-tap seek state: 10s steps, side switch resets the count, signed labels.
 * Timings come from bear's Oct 2025+ YouTube recording (29 Nov DEVLOG).
 */
object SeekLogic {
    const val STEP = 10
    const val HOLD_MS = 550L
    const val FADE_OUT_MS = 150L
    const val FADE_IN_MS = 80L
    const val CHEVRON_MS = 250L
    /** Same-side single tap still seeks (existing 800 ms window). */
    const val FOLLOW_MS = 800L
    /** Center of the indicator, as a fraction of player width from the tapped edge. */
    const val EDGE_INSET = 0.225f
    const val FIRST_SLIDE = 0.15f
    const val CHEVRON_TRAVEL = 1.25f

    data class State(val side: Int = 0, val accum: Int = 0)

    fun tap(prev: State, side: Int): State {
        val accum = if (side != prev.side) STEP else prev.accum + STEP
        return State(side, accum)
    }

    fun isFirst(state: State) = state.accum == STEP

    fun label(side: Int, accum: Int): String =
        if (side < 0) "-$accum" else "+$accum"

    fun isFollowUp(nowMs: Long, lastSeekAt: Long, side: Int, seekSide: Int): Boolean =
        nowMs - lastSeekAt < FOLLOW_MS && side == seekSide

    fun sideOf(x: Float, width: Float): Int = if (x < width / 2f) -1 else 1
}
