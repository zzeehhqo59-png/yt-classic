package com.bear.ytclassic

import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.exoplayer2.text.Cue
import com.google.android.exoplayer2.ui.SubtitleView

/** Caption style block with a live [SubtitleView] preview for the settings AV page. */
object SettingsCaptions {
    private const val SAMPLE = "ตัวอย่างคำบรรยาย"

    fun add(a: AppCompatActivity, rows: SettingsRows, list: LinearLayout, rebuild: () -> Unit) {
        rows.header("สไตล์คำบรรยาย")
        addPreview(a, rows, list)
        rows.item("ขนาดตัวอักษร", Captions.sizeNames.getOrElse(Prefs.ccFontSize) { "ปกติ" }) {
            AlertDialog.Builder(a).setTitle("ขนาดตัวอักษร")
                .setSingleChoiceItems(Captions.sizeNames, Prefs.ccFontSize) { dlg, w ->
                    dlg.dismiss(); Prefs.ccFontSize = w; rebuild()
                }.setNegativeButton("ยกเลิก", null).show()
        }
        rows.item("พื้นหลังคำบรรยาย", Captions.bgSummary(Prefs.ccBg)) {
            AlertDialog.Builder(a).setTitle("พื้นหลังคำบรรยาย")
                .setSingleChoiceItems(Captions.bgNames, Prefs.ccBg) { dlg, w ->
                    dlg.dismiss(); Prefs.ccBg = w; rebuild()
                }.setNegativeButton("ยกเลิก", null).show()
        }
        rows.item("ตำแหน่งคำบรรยาย", Captions.posNames.getOrElse(Prefs.ccPos) { Captions.posNames[0] }) {
            AlertDialog.Builder(a).setTitle("ตำแหน่งคำบรรยาย")
                .setSingleChoiceItems(Captions.posNames, Prefs.ccPos) { dlg, w ->
                    dlg.dismiss(); Prefs.ccPos = w; rebuild()
                }.setNegativeButton("ยกเลิก", null).show()
        }
        rows.note("สไตล์นี้ใช้กับคำบรรยายทุกที่ที่วิดีโอเล่น (แนวตั้ง แนวนอน และเต็มจอ)")
    }

    private fun addPreview(a: AppCompatActivity, rows: SettingsRows, list: LinearLayout) {
        val box = FrameLayout(a).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rows.px(160)).apply {
                marginStart = rows.px(16); marginEnd = rows.px(16); topMargin = rows.px(4); bottomMargin = rows.px(8)
            }
            setBackgroundColor(0xFF000000.toInt())
            contentDescription = "ตัวอย่างคำบรรยาย"
        }
        val view = SubtitleView(a).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        box.addView(view)
        list.addView(box)
        CaptionsApply.applyTo(view)
        view.setCues(listOf(sampleCue()))
        view.post {
            CaptionsApply.applyTo(view)
            view.setCues(listOf(sampleCue()))
        }
    }

    private fun sampleCue(): Cue {
        val b = Cue.Builder().setText(SAMPLE)
        when (Prefs.ccPos) {
            Captions.POS_CENTER -> b
                .setLine(0.5f, Cue.LINE_TYPE_FRACTION)
                .setLineAnchor(Cue.ANCHOR_TYPE_MIDDLE)
                .setPosition(0.5f)
                .setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE)
            Captions.POS_RIGHT -> b
                .setLine(0.92f, Cue.LINE_TYPE_FRACTION)
                .setLineAnchor(Cue.ANCHOR_TYPE_END)
                .setPosition(1f)
                .setPositionAnchor(Cue.ANCHOR_TYPE_END)
            else -> b
                .setLine(1f, Cue.LINE_TYPE_FRACTION)
                .setLineAnchor(Cue.ANCHOR_TYPE_END)
                .setPosition(0.5f)
                .setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE)
        }
        return b.build()
    }
}
