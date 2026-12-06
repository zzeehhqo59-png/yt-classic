package com.bear.ytclassic

import android.content.Context
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 6.3.9 pure plan for "ดาวน์โหลดทั้งหมด": what gets queued and why the rest is skipped. */
object PlaylistDownloadPlan {
    const val CONFIRM_OVER = 50
    data class Plan(val queue: List<VideoItem>, val already: Int, val blocked: Int) {
        val skipped get() = already + blocked
    }

    /** [rows]: existing download rows. A video already downloaded / downloading in any quality is skipped. */
    fun plan(items: List<VideoItem>, rows: List<DlLogic.Row>): Plan {
        val have = rows.filter { it.status != Downloads.FAILED }.map { it.url }.toSet()
        val seen = HashSet<String>()
        var already = 0; var blocked = 0
        val queue = buildList {
            for (v in items) {
                if (!seen.add(v.url)) continue
                when {
                    DlLogic.gateReason(v.kind, v.live, v.upcoming, v.members, v.paid) != null -> blocked++
                    v.url in have -> already++
                    else -> add(v)
                }
            }
        }
        return Plan(queue, already, blocked)
    }

    fun needsConfirm(p: Plan) = p.queue.size > CONFIRM_OVER

    fun summary(p: Plan): String = buildString {
        append("จะดาวน์โหลด ${p.queue.size} วิดีโอ")
        if (p.already > 0) append(" · ข้ามที่มีอยู่แล้ว ${p.already}")
        if (p.blocked > 0) append(" · ข้ามที่ดาวน์โหลดไม่ได้ ${p.blocked}")
    }
}

/** "ดาวน์โหลดทั้งหมด" for a playlist / local list: one quality choice for every video, then the queue. */
object PlaylistDownload {
    fun start(c: Context, scope: CoroutineScope, items: List<VideoItem>) {
        scope.launch {
            val plan = withContext(Dispatchers.IO) { PlaylistDownloadPlan.plan(items, Downloads.rows()) }
            if (plan.queue.isEmpty()) {
                Toast.makeText(c, if (plan.already > 0) "ดาวน์โหลดครบแล้ว" else "ไม่มีวิดีโอที่ดาวน์โหลดได้", Toast.LENGTH_SHORT).show(); return@launch
            }
            chooseQuality(c, plan) { audio, height ->
                val go = { DlNetwork.check(c, plan.queue.size) { wait -> enqueue(c, scope, plan.queue, audio, height, wait) } }
                if (!PlaylistDownloadPlan.needsConfirm(plan)) go()
                else AlertDialog.Builder(c).setTitle("ดาวน์โหลด ${plan.queue.size} วิดีโอ?")
                    .setMessage("ใช้พื้นที่และเน็ตมาก ดาวน์โหลดทีละวิดีโอตามลำดับ")
                    .setPositiveButton("ดาวน์โหลด") { _, _ -> go() }.setNegativeButton("ยกเลิก", null).show()
            }
        }
    }

    private fun chooseQuality(c: Context, plan: PlaylistDownloadPlan.Plan, done: (Boolean, Int) -> Unit) {
        val heights = Prefs.qualityHeights.toList()
        val labels = heights.map { if (it == 0) "สูงสุดที่มี" else "ไม่เกิน ${it}p" } + "เสียงอย่างเดียว (m4a)"
        var sel = if (Prefs.dlAudioOnly) labels.size - 1 else heights.indexOf(Prefs.dlQuality).coerceAtLeast(0)
        AlertDialog.Builder(c).setTitle("คุณภาพสำหรับทุกวิดีโอ")
            .setSingleChoiceItems(labels.toTypedArray(), sel) { _, w -> sel = w }
            .setMessage(null)
            .setPositiveButton("ต่อไป") { _, _ ->
                if (sel == labels.size - 1) done(true, 0) else done(false, heights[sel])
            }
            .setNegativeButton("ยกเลิก", null).show()
        Toast.makeText(c, PlaylistDownloadPlan.summary(plan), Toast.LENGTH_LONG).show()
    }

    private fun enqueue(c: Context, scope: CoroutineScope, list: List<VideoItem>, audio: Boolean, height: Int, waitWifi: Boolean) {
        scope.launch {
            val first = withContext(Dispatchers.IO) { Downloads.addAll(list, audio, height, waitWifi) }
            if (first <= 0) return@launch
            if (waitWifi) Toast.makeText(c, "จะดาวน์โหลด ${list.size} วิดีโอเมื่อเปิดแอปตอนมี Wi-Fi", Toast.LENGTH_LONG).show()
            else {
                DownloadService.send(c, DownloadService.ACTION_START, first)
                Toast.makeText(c, "เพิ่ม ${list.size} วิดีโอในคิวดาวน์โหลดแล้ว", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
