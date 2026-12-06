package com.bear.ytclassic

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/** 6.3.9 links out of the app: share at a time, open in a browser / other app, copy (pure parts first). */
object LinkShare {
    /** Shorter than this into the video, sharing never offers "at time". */
    const val MIN_AT_SEC = 5

    fun videoId(url: String): String? = (SharedLinkParser.parseUrl(url) as? SharedLink.Video)?.id

    /** The link that opens [url] on YouTube (Shorts keep /shorts/). */
    fun webUrl(url: String): String {
        val l = SharedLinkParser.parseUrl(url)
        return when (l) {
            is SharedLink.Video -> l.url
            else -> url
        }
    }

    /** youtu.be/ID?t=83 for "แชร์ที่ 1:23"; null when the time is too early, live or not a normal video. */
    fun atTimeUrl(url: String, positionSec: Long, live: Boolean): String? {
        if (live || positionSec < MIN_AT_SEC) return null
        val v = SharedLinkParser.parseUrl(url) as? SharedLink.Video ?: return null
        if (v.short) return null
        return "https://youtu.be/${v.id}?t=$positionSec"
    }

    /** "1:23" / "1:02:03". */
    fun clock(sec: Long): String {
        val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}

/** Always a chooser (no remembered default), so a browser or the YouTube app can be picked each time. */
fun Context.openElsewhere(url: String) {
    if (Playback.state.value.item?.url?.let { LinkShare.webUrl(it) == LinkShare.webUrl(url) } == true) {
        runCatching { Playback.player.pause() }
    }
    val view = Intent(Intent.ACTION_VIEW, Uri.parse(LinkShare.webUrl(url)))
    try { startActivity(Intent.createChooser(view, "เปิดด้วย")) }
    catch (_: ActivityNotFoundException) { Toast.makeText(this, "ไม่มีแอปที่เปิดลิงก์นี้ได้", Toast.LENGTH_SHORT).show() }
}

fun Context.copyLink(url: String) {
    (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("ลิงก์", url))
    Toast.makeText(this, "คัดลอกลิงก์แล้ว", Toast.LENGTH_SHORT).show()
}

/** Watch page share: if the playing video is past [LinkShare.MIN_AT_SEC], offer "แชร์ที่ 1:23" too. */
fun Context.shareFromWatch(item: VideoItem) {
    val st = Playback.state.value
    val pos = if (st.item?.url == item.url) runCatching { Playback.player.currentPosition / 1000 }.getOrDefault(0L) else 0L
    val at = LinkShare.atTimeUrl(item.url, pos, item.live || st.item?.live == true)
    if (at == null) { shareUrl(item.url); return }
    sheet { box, dlg ->
        box.sheetTitle("แชร์")
        box.sheetRow(R.drawable.ic_share, "แชร์ลิงก์วิดีโอ") { dlg.dismiss(); shareUrl(item.url) }
        box.sheetRow(R.drawable.ic_link, "แชร์ที่ ${LinkShare.clock(pos)}") { dlg.dismiss(); shareUrl(at) }
    }
}

/** Channel page share sheet: link / open elsewhere / copy (QR was cut from 6.3.9). */
fun Context.channelShareSheet(url: String, name: String) = sheet { box, dlg ->
    box.sheetTitle(name.ifBlank { "ช่อง" })
    box.sheetRow(R.drawable.ic_share, "แชร์ลิงก์ช่อง") { dlg.dismiss(); shareUrl(url) }
    box.sheetRow(R.drawable.ic_open_in_new, "เปิดในเบราว์เซอร์/แอปอื่น") { dlg.dismiss(); openElsewhere(url) }
    box.sheetRow(R.drawable.ic_copy, "คัดลอกลิงก์") { dlg.dismiss(); copyLink(url) }
}
