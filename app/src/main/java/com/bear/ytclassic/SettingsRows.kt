package com.bear.ytclassic

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.switchmaterial.SwitchMaterial

/** Shared title+summary rows, section headers, and category rows for Settings. */
class SettingsRows(private val a: AppCompatActivity, private val list: LinearLayout) {
    private val d get() = a.resources.displayMetrics.density
    fun px(v: Int) = (v * d).toInt()
    fun color(id: Int) = ContextCompat.getColor(a, id)

    fun header(title: String) {
        if (list.childCount > 0) list.addView(View(a).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1)).apply { topMargin = px(8) }
            setBackgroundColor(color(R.color.divider))
        })
        list.addView(TextView(a).apply {
            text = title
            textSize = 14f
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            setTextColor(color(R.color.text2))
            setPadding(px(16), px(16), px(16), px(8))
        })
    }

    fun category(icon: Int, title: String, summary: String, onClick: () -> Unit) {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(64)
            setPadding(px(16), px(10), px(12), px(10))
            val tv = android.util.TypedValue()
            a.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            setBackgroundResource(tv.resourceId)
            setOnClickListener { onClick() }
        }
        row.addView(ImageView(a).apply {
            setImageResource(icon)
            setColorFilter(color(R.color.text1))
            layoutParams = LinearLayout.LayoutParams(px(24), px(24)).apply { marginEnd = px(16) }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        val texts = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(a).apply { text = title; textSize = 16f; setTextColor(color(R.color.text1)) })
        texts.addView(TextView(a).apply { text = summary; textSize = 14f; setTextColor(color(R.color.text2)); setPadding(0, px(2), 0, 0) })
        row.addView(texts)
        row.addView(ImageView(a).apply {
            setImageResource(R.drawable.ic_chevron_right)
            setColorFilter(color(R.color.text2))
            layoutParams = LinearLayout.LayoutParams(px(20), px(20))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        list.addView(row)
    }

    fun rowBase(title: String, summary: String?): Triple<LinearLayout, LinearLayout, TextView?> {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(64)
            setPadding(px(16), px(10), px(16), px(10))
            val tv = android.util.TypedValue()
            a.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            setBackgroundResource(tv.resourceId)
        }
        val texts = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(a).apply { text = title; textSize = 16f; setTextColor(color(R.color.text1)) })
        val sum = summary?.let {
            TextView(a).apply { text = it; textSize = 14f; setTextColor(color(R.color.text2)); setPadding(0, px(2), 0, 0) }
                .also { s -> texts.addView(s) }
        }
        row.addView(texts)
        list.addView(row)
        return Triple(row, texts, sum)
    }

    fun item(title: String, summary: String?, onClick: () -> Unit) {
        rowBase(title, summary).first.setOnClickListener { onClick() }
    }

    fun switch(title: String, summary: String, value: Boolean, enabled: Boolean = true, set: (Boolean) -> Unit) {
        val (row, _, _) = rowBase(title, summary)
        val sw = SwitchMaterial(a).apply { isChecked = value; isEnabled = enabled; isClickable = false; setPadding(px(12), 0, 0, 0) }
        row.addView(sw)
        row.isEnabled = enabled
        row.alpha = if (enabled) 1f else 0.5f
        row.setOnClickListener { sw.isChecked = !sw.isChecked; set(sw.isChecked) }
    }

    fun note(text: String) {
        list.addView(TextView(a).apply {
            this.text = text
            textSize = 12f
            setTextColor(color(R.color.text3))
            setPadding(px(16), 0, px(16), px(8))
        })
    }
}
