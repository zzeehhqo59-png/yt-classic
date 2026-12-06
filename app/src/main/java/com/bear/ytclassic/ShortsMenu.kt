package com.bear.ytclassic

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import android.text.method.LinkMovementMethod
import com.google.android.material.bottomsheet.BottomSheetDialog

/** Top-right ⋮ sheet for a Shorts clip. No report / no send-feedback rows. */
object ShortsMenu {
    interface Actions {
        fun hideUi()
        fun hideVideo()
        fun hideChannel()
        fun qualityChanged()
        fun captionsChanged()
    }

    fun show(c: Context, item: VideoItem, actions: Actions) {
        val dlg = BottomSheetDialog(c)
        val v = LayoutInflater.from(c).inflate(R.layout.sheet_shorts_menu, null)
        dlg.setContentView(v)
        dlg.roundContainer()
        val meta = ShortsPlayback.clip(item.url)
        v.findViewById<View>(R.id.menuDesc).setOnClickListener {
            dlg.dismiss()
            showDescription(c, item, meta?.description ?: "")
        }
        v.findViewById<View>(R.id.menuDownload).setOnClickListener {
            dlg.dismiss()
            Downloads.start(c, item)
        }
        v.findViewById<View>(R.id.menuOpenElsewhere).setOnClickListener {
            dlg.dismiss()
            runCatching { ShortsPlayback.pause() }
            c.openElsewhere(ShortsLogic.shareUrl(item.url))
        }
        v.findViewById<View>(R.id.menuClear).setOnClickListener {
            dlg.dismiss()
            actions.hideUi()
        }
        val hasCc = meta?.hasCaptions == true
        v.findViewById<View>(R.id.menuCc).setOnClickListener {
            if (hasCc) {
                ShortsPlayback.setCaptions(!ShortsPlayback.ccOn)
                actions.captionsChanged()
            } else {
                Toast.makeText(c, "คลิปนี้ไม่มีคำบรรยาย", Toast.LENGTH_SHORT).show()
            }
            dlg.dismiss()
        }
        val shownH = if (ShortsPlayback.userPickedQuality) (meta?.height ?: 0) else ShortsPlayback.playingHeight()
        v.findViewById<TextView>(R.id.menuQualityValue).text = ShortsClip.qualityMenuLabel(ShortsPlayback.userPickedQuality, shownH)
        v.findViewById<View>(R.id.menuQuality).setOnClickListener {
            dlg.dismiss()
            pickQuality(c, meta, actions)
        }
        v.findViewById<View>(R.id.menuHide).setOnClickListener {
            dlg.dismiss()
            actions.hideVideo()
        }
        v.findViewById<View>(R.id.menuHideChannel).setOnClickListener {
            dlg.dismiss()
            actions.hideChannel()
        }
        dlg.show()
    }

    private fun showDescription(c: Context, item: VideoItem, desc: CharSequence) {
        val dlg = BottomSheetDialog(c)
        val v = LayoutInflater.from(c).inflate(R.layout.sheet_shorts_desc, null)
        dlg.setContentView(v)
        dlg.roundContainer()
        v.findViewById<View>(R.id.descClose).setOnClickListener { dlg.dismiss() }
        val tv = v.findViewById<TextView>(R.id.descText)
        val body = desc.takeIf { it.isNotBlank() } ?: item.title.ifBlank { "ไม่มีคำอธิบาย" }
        tv.text = body
        tv.movementMethod = LinkMovementMethod.getInstance()
        dlg.show()
    }

    private fun pickQuality(c: Context, meta: ShortsPlayback.Clip?, actions: Actions) {
        val heights = meta?.heights ?: emptyList()
        if (heights.isEmpty()) {
            Toast.makeText(c, "ยังไม่มีตัวเลือกคุณภาพ", Toast.LENGTH_SHORT).show()
            return
        }
        val choices = ShortsClip.qualityChoices(heights, meta?.autoIndex ?: 0, ShortsPlayback.playingHeight())
        val labels = choices.map { it.label }.toTypedArray()
        val current = if (ShortsPlayback.userPickedQuality) meta?.qualityIndex ?: -1 else -1
        val checked = choices.indexOfFirst { it.index == current }.coerceAtLeast(0)
        AlertDialog.Builder(c)
            .setTitle("คุณภาพ")
            .setSingleChoiceItems(labels, checked) { d, which ->
                val choice = choices.getOrNull(which) ?: return@setSingleChoiceItems
                ShortsPlayback.setQuality(choice.index)
                actions.qualityChanged()
                d.dismiss()
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }
}
