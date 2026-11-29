package com.bear.ytclassic

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils

/**
 * Current YouTube-style double-tap seek indicator: white signed seconds and a thin
 * stroke chevron, no veil, pill, ripple or dimming. Animators are cancelled on detach.
 */
class SeekOverlay @JvmOverloads constructor(c: Context, attrs: AttributeSet? = null) : View(c, attrs) {
    private val d = resources.displayMetrics.density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 18f * d
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(3.2f * d, 0f, 1.2f * d, 0x99000000.toInt())
    }
    private val chevPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = textPaint.textSize * 0.085f
        setShadowLayer(3.2f * d, 0f, 1.2f * d, 0x99000000.toInt())
    }
    private val chevPath = Path()
    private var side = 0
    private var seconds = 0
    private var looping = false
    private var appear = 1f
    private var blockAlpha = 0f
    private var loopPhase = 0f
    private var appearAnim: ValueAnimator? = null
    private var fadeAnim: ValueAnimator? = null
    private var loopAnim: ValueAnimator? = null
    private var endAction: (() -> Unit)? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = INVISIBLE
        // Pass taps through to the player under this overlay.
        isClickable = false
        isFocusable = false
    }

    /** Show or update the indicator for [side] (−1 rewind, +1 forward) and cumulative [seconds]. */
    fun pulse(side: Int, seconds: Int) {
        val first = this.side != side || seconds == SeekLogic.STEP
        this.side = side
        this.seconds = seconds
        endAction = null
        stop(fadeAnim); fadeAnim = null
        visibility = VISIBLE
        if (first) {
            stopLoop()
            startAppear()
        } else {
            stop(appearAnim); appearAnim = null
            appear = 1f
            blockAlpha = 1f
            startLoop()
            invalidate()
        }
    }

    fun fadeOut(onEnd: (() -> Unit)? = null) {
        stop(appearAnim); appearAnim = null
        stop(fadeAnim)
        endAction = onEnd
        if (visibility != VISIBLE || blockAlpha <= 0f) {
            finishHide()
            return
        }
        fadeAnim = ValueAnimator.ofFloat(blockAlpha, 0f).apply {
            duration = SeekLogic.FADE_OUT_MS
            addUpdateListener {
                blockAlpha = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (fadeAnim === this@apply) finishHide()
                }
            })
            start()
        }
    }

    fun cancel() {
        stop(appearAnim); appearAnim = null
        stop(fadeAnim); fadeAnim = null
        stopLoop()
        endAction = null
        blockAlpha = 0f
        appear = 1f
        side = 0
        seconds = 0
        visibility = INVISIBLE
    }


    private fun stop(anim: ValueAnimator?) {
        anim ?: return
        anim.removeAllListeners()
        anim.removeAllUpdateListeners()
        anim.cancel()
    }

    private fun startAppear() {
        stop(appearAnim)
        appear = 0f
        blockAlpha = 0f
        appearAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SeekLogic.FADE_IN_MS
            addUpdateListener {
                appear = it.animatedValue as Float
                blockAlpha = appear
                invalidate()
            }
            start()
        }
    }

    private fun startLoop() {
        if (looping) return
        looping = true
        loopPhase = 0f
        stop(loopAnim)
        loopAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SeekLogic.CHEVRON_MS
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                loopPhase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopLoop() {
        looping = false
        stop(loopAnim); loopAnim = null
        loopPhase = 0f
    }

    private fun finishHide() {
        val cb = endAction
        endAction = null
        stopLoop()
        fadeAnim = null
        blockAlpha = 0f
        appear = 1f
        side = 0
        seconds = 0
        visibility = INVISIBLE
        cb?.invoke()
    }

    override fun onDetachedFromWindow() {
        cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(cv: Canvas) {
        if (side == 0 || seconds <= 0 || blockAlpha <= 0f) return
        val dir = if (side < 0) -1f else 1f
        val label = SeekLogic.label(side, seconds)
        val textW = textPaint.measureText(label)
        val fm = textPaint.fontMetrics
        val chevH = textPaint.textSize * 0.78f
        val chevW = chevH * 0.55f
        val gap = 6f * d
        val blockW = textW + gap + chevW
        val restX = if (side < 0) width * SeekLogic.EDGE_INSET else width * (1f - SeekLogic.EDGE_INSET)
        val slide = if (looping) 0f else (1f - appear) * -dir * SeekLogic.FIRST_SLIDE * chevW
        val cx = restX + slide
        val midY = height / 2f
        val baseline = midY - (fm.ascent + fm.descent) / 2f
        val left = cx - blockW / 2f
        val textX = if (side < 0) left + chevW + gap else left
        val slotX = if (side < 0) left else left + textW + gap

        val a = (blockAlpha * 255f).toInt().coerceIn(0, 255)
        textPaint.alpha = a
        textPaint.setShadowLayer(3.2f * d, 0f, 1.2f * d, ColorUtils.setAlphaComponent(0x99000000.toInt(), (0x99 * blockAlpha).toInt()))
        cv.drawText(label, textX, baseline, textPaint)

        if (looping) {
            drawChevron(cv, slotX, midY, chevW, chevH, dir, loopPhase)
            drawChevron(cv, slotX, midY, chevW, chevH, dir, (loopPhase + 0.5f) % 1f)
        } else {
            drawChevron(cv, slotX, midY, chevW, chevH, dir, 0f, appearAlpha = 1f, travel = 0f)
        }
    }

    private fun drawChevron(
        cv: Canvas,
        slotX: Float,
        midY: Float,
        chevW: Float,
        chevH: Float,
        dir: Float,
        phase: Float,
        appearAlpha: Float = 1f,
        travel: Float = SeekLogic.CHEVRON_TRAVEL
    ) {
        val t = phase.coerceIn(0f, 1f)
        val dx = dir * t * travel * chevW
        val alphaMul = if (looping) (1f - t) else appearAlpha
        val a = (blockAlpha * alphaMul * 255f).toInt().coerceIn(0, 255)
        if (a <= 0) return
        chevPaint.alpha = a
        chevPaint.strokeWidth = textPaint.textSize * 0.085f
        chevPaint.setShadowLayer(3.2f * d, 0f, 1.2f * d, ColorUtils.setAlphaComponent(0x99000000.toInt(), (0x99 * blockAlpha * alphaMul).toInt()))
        val x = slotX + dx
        val top = midY - chevH / 2f
        val tip = if (dir > 0f) x + chevW else x
        val back = if (dir > 0f) x else x + chevW
        chevPath.reset()
        chevPath.moveTo(back, top)
        chevPath.lineTo(tip, midY)
        chevPath.lineTo(back, top + chevH)
        cv.drawPath(chevPath, chevPaint)
    }
}
