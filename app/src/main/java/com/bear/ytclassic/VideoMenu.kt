package com.bear.ytclassic

import android.content.Context
import android.content.Intent
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

/** Opens a list item: video -> watch page, channel -> channel page, playlist -> playlist page. */
fun Context.openItem(v: VideoItem, shorts: List<VideoItem>? = null) = when (v.kind) {
    1 -> openChannel(v.url, v.title, v.avatar)
    2 -> startActivity(SeriesActivity.intent(this, v.url, v.title, v.channelUrl))
    else -> if (v.isShortClip()) {
        val list = (shorts ?: listOf(v)).filter { it.isShortClip() }.ifEmpty { listOf(v) }
        val start = list.indexOfFirst { it.url == v.url }.coerceAtLeast(0)
        ShortsNav.open(this, list, start)
    } else openVideo(v)
}

/** ⋮ menu of a video row. [extra] adds screen-specific actions (e.g. remove from history). */
fun View.showVideoMenu(v: VideoItem, extra: List<Pair<String, () -> Unit>> = emptyList()) {
    val c = context
    val m = PopupMenu(c, this)
    val actions = ArrayList<() -> Unit>()
    fun add(title: String, a: () -> Unit) { m.menu.add(0, actions.size, actions.size, title); actions.add(a) }
    if (v.kind == 0) {
        if (PlayQueue.isPlayable(v)) {
            add("เล่นเป็นเพลงถัดไป") {
                PlayQueue.playNext(v); Toast.makeText(c, "จะเล่นเป็นเพลงถัดไป", Toast.LENGTH_SHORT).show()
            }
            add("เพิ่มลงในคิว") {
                PlayQueue.add(v); Toast.makeText(c, "เพิ่มลงในคิวแล้ว", Toast.LENGTH_SHORT).show()
            }
        }
        val inWl = Playlists.contains(Playlists.WATCH_LATER, v.url)
        if (!inWl) add("บันทึกลงในดูภายหลัง") {
            Playlists.add(Playlists.WATCH_LATER, v); Toast.makeText(c, "บันทึกลงในดูภายหลังแล้ว", Toast.LENGTH_SHORT).show()
        }
        add("บันทึกลงในเพลย์ลิสต์…") { c.saveToPlaylist(v) }
        if (!v.live && !v.upcoming) add("ดาวน์โหลด") { Downloads.start(c, v) }
    }
    extra.forEach { (t, a) -> add(t, a) }
    add("แชร์") { c.shareUrl(v.url) }
    m.setOnMenuItemClickListener { actions[it.itemId](); true }
    m.show()
}

fun Context.shareUrl(url: String) {
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "แชร์"))
}

fun Context.askName(title: String, initial: String, done: (String) -> Unit) {
    val edit = EditText(this).apply {
        setText(initial); setSelection(initial.length); hint = "ชื่อเพลย์ลิสต์"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        isSingleLine = true
    }
    val pad = (20 * resources.displayMetrics.density).toInt()
    val box = FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(edit) }
    AlertDialog.Builder(this).setTitle(title).setView(box)
        .setPositiveButton("ตกลง") { _, _ -> edit.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done) }
        .setNegativeButton("ยกเลิก", null).show()
}
