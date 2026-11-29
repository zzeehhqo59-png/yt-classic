package com.bear.ytclassic

import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * Decides whether a swipe on the video should enter or leave fullscreen.
 * Portrait swipe-down to minimize is handled separately by [WatchMinimize] / [DragFrame].
 */
object SwipeFullscreen {
    enum class Action { NONE, ENTER, EXIT }

    /** Minimum travel, as a multiple of [ViewConfiguration.getScaledTouchSlop]. */
    const val SLOP_MULT = 2.5f
    /** Same mostly-vertical factor [DragFrame] uses for minimize. */
    const val VERTICAL_RATIO = 1.3f
    /** Slow but deliberate swipes (no fling) must travel at least this many slops. */
    const val SLOW_SWIPE_SLOP_MULT = 6f

    fun decide(
        dx: Float,
        dy: Float,
        velocityY: Float,
        touchSlopPx: Int,
        minFlingVelocityPx: Int,
        landscape: Boolean,
        enabled: Boolean,
    ): Action {
        if (!enabled) return Action.NONE
        val slop = touchSlopPx.coerceAtLeast(1)
        if (abs(dy) < slop * SLOP_MULT) return Action.NONE
        if (abs(dy) <= abs(dx) * VERTICAL_RATIO) return Action.NONE
        val flung = abs(velocityY) >= minFlingVelocityPx
        val longSwipe = abs(dy) >= slop * SLOW_SWIPE_SLOP_MULT
        if (!flung && !longSwipe) return Action.NONE
        return when {
            landscape && dy > 0f -> Action.EXIT
            !landscape && dy < 0f -> Action.ENTER
            else -> Action.NONE
        }
    }

    /** Tracks a pointer and calls [go] on ACTION_UP when [decide] is not [Action.NONE]. */
    class Tracker(
        config: ViewConfiguration,
        private val landscape: () -> Boolean,
        private val enabled: () -> Boolean,
        private val go: (Action) -> Unit,
    ) {
        private val slop = config.scaledTouchSlop
        private val minFling = config.scaledMinimumFlingVelocity
        private var downX = 0f
        private var downY = 0f
        private var tracker: VelocityTracker? = null

        fun onTouch(ev: MotionEvent) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    recycle()
                    tracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                }
                MotionEvent.ACTION_MOVE -> tracker?.addMovement(ev)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracker?.addMovement(ev)
                    tracker?.computeCurrentVelocity(1000)
                    val vy = tracker?.yVelocity ?: 0f
                    recycle()
                    if (ev.actionMasked != MotionEvent.ACTION_UP) return
                    val action = decide(ev.x - downX, ev.y - downY, vy, slop, minFling, landscape(), enabled())
                    if (action != Action.NONE) go(action)
                }
            }
        }

        fun cancel() { recycle() }

        private fun recycle() {
            tracker?.recycle()
            tracker = null
        }
    }
}
