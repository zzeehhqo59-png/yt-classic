package com.bear.ytclassic

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.View
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 6.3.9 pure day labels for ประวัติการดู: วันนี้ / เมื่อวาน / weekday this week / date. */
object HistoryGrouping {
    private val months = arrayOf("มกราคม", "กุมภาพันธ์", "มีนาคม", "เมษายน", "พฤษภาคม", "มิถุนายน",
        "กรกฎาคม", "สิงหาคม", "กันยายน", "ตุลาคม", "พฤศจิกายน", "ธันวาคม")
    private val days = arrayOf("วันจันทร์", "วันอังคาร", "วันพุธ", "วันพฤหัสบดี", "วันศุกร์", "วันเสาร์", "วันอาทิตย์")

    /** History search: SQL over the whole table (D12), LIKE with % and _ taken literally. */
    const val SEARCH_WHERE = "(title LIKE ? ESCAPE '\\' OR channel LIKE ? ESCAPE '\\')"
    fun likePattern(q: String) = "%" + q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    fun day(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    fun label(ms: Long, nowMs: Long, zone: ZoneId): String {
        val d = day(ms, zone); val today = day(nowMs, zone)
        val ago = ChronoUnit.DAYS.between(d, today)
        return when {
            ago <= 0L -> "วันนี้"
            ago == 1L -> "เมื่อวาน"
            ago < 7L -> days[d.dayOfWeek.value - 1]
            d.year == today.year -> "${d.dayOfMonth} ${months[d.monthValue - 1]}"
            else -> "${d.dayOfMonth} ${months[d.monthValue - 1]} ${d.year + 543}"
        }
    }

    /** Label shown above position [i] (null when it is the same day as the row before). */
    fun headerAt(times: List<Long>, i: Int, nowMs: Long, zone: ZoneId): String? {
        val t = times.getOrNull(i) ?: return null
        if (i > 0 && day(times[i - 1], zone) == day(t, zone)) return null
        return label(t, nowMs, zone)
    }
}

/** Draws the day label above the first video of each day (no extra rows: positions and taps stay the same). */
class DayHeaderDecoration(private val timeAt: (Int) -> Long?) : RecyclerView.ItemDecoration() {
    private val zone = ZoneId.systemDefault()
    private var paint: Paint? = null

    private fun header(pos: Int): String? {
        val t = timeAt(pos) ?: return null
        val prev = if (pos > 0) timeAt(pos - 1) else null
        return HistoryGrouping.headerAt(listOfNotNull(prev, t), if (prev == null) 0 else 1, System.currentTimeMillis(), zone)
    }

    override fun getItemOffsets(out: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val pos = parent.getChildAdapterPosition(view)
        if (pos != RecyclerView.NO_POSITION && header(pos) != null) out.top = (40 * view.resources.displayMetrics.density).toInt()
    }

    override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val d = parent.resources.displayMetrics.density
        val p = paint ?: Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(parent.context, R.color.text1)
            textSize = 16 * parent.resources.displayMetrics.scaledDensity
            typeface = Typeface.DEFAULT_BOLD
        }.also { paint = it }
        for (n in 0 until parent.childCount) {
            val v = parent.getChildAt(n)
            val pos = parent.getChildAdapterPosition(v)
            if (pos == RecyclerView.NO_POSITION) continue
            val label = header(pos) ?: continue
            c.drawText(label, 16 * d, v.top - 12 * d + v.translationY, p)
        }
    }
}
