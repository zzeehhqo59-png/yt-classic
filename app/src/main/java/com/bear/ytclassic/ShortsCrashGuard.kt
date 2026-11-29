package com.bear.ytclassic

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

/** User-facing copy when the Shorts screen fails. Does not replace fixing the crash. */
object ShortsCrashGuard {
    const val MESSAGE = "เปิด Shorts ไม่สำเร็จ"

    fun errorView(ctx: Context): View {
        val pad = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24f, ctx.resources.displayMetrics).toInt()
        val tv = TextView(ctx).apply {
            text = MESSAGE
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
        }
        return FrameLayout(ctx).apply {
            setBackgroundColor(Color.BLACK)
            addView(tv, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ))
        }
    }
}
