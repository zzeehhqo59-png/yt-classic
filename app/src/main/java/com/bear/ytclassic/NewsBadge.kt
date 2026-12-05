package com.bear.ytclassic

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import androidx.core.content.ContextCompat

/** Small rounded "สำนักข่าว" label put right after the channel name in a text line (6.3.8). */
object NewsBadge {
    const val LABEL = "สำนักข่าว"

    fun after(c: Context, line: String, channel: String): CharSequence {
        val at = if (channel.isNotBlank() && line.startsWith(channel)) channel.length else 0
        val sb = SpannableStringBuilder(line)
        val insert = if (at == 0) "$LABEL " else " $LABEL"
        sb.insert(at, insert)
        val start = if (at == 0) 0 else at + 1
        val fg = ContextCompat.getColor(c, R.color.text2)
        val d = c.resources.displayMetrics.density
        sb.setSpan(Span(fg and 0x00FFFFFF or 0x26000000, fg, 4 * d, 5 * d), start, start + LABEL.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }

    private class Span(private val bg: Int, private val fg: Int, private val radius: Float, private val padH: Float) : ReplacementSpan() {
        private val scale = 0.85f
        override fun getSize(p: Paint, t: CharSequence, s: Int, e: Int, fm: Paint.FontMetricsInt?): Int {
            val old = p.textSize
            p.textSize = old * scale
            val w = p.measureText(t, s, e)
            p.textSize = old
            return (w + padH * 2).toInt() + 1
        }

        override fun draw(c: Canvas, t: CharSequence, s: Int, e: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
            val oldSize = p.textSize; val oldColor = p.color
            p.textSize = oldSize * scale
            val w = p.measureText(t, s, e)
            val fm = p.fontMetrics
            val h = fm.descent - fm.ascent
            val cy = (top + bottom) / 2f
            p.color = bg
            c.drawRoundRect(RectF(x, cy - h / 2, x + w + padH * 2, cy + h / 2), radius, radius, p)
            p.color = fg
            c.drawText(t, s, e, x + padH, cy - (fm.ascent + fm.descent) / 2, p)
            p.textSize = oldSize; p.color = oldColor
        }
    }
}
