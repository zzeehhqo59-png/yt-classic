package com.bear.ytclassic

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** "แชร์" from another app (ACTION_SEND text/plain): hand the text to [MainActivity] in this app's own task. */
class ShareReceiverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.takeIf { it.action == Intent.ACTION_SEND }?.let {
            listOfNotNull(it.getStringExtra(Intent.EXTRA_TEXT), it.getStringExtra(Intent.EXTRA_SUBJECT)).joinToString(" ")
        }
        if (SharedLinkParser.parse(text) == SharedLink.Unsupported) {
            Toast.makeText(this, "ไม่พบลิงก์ YouTube ในข้อความที่แชร์", Toast.LENGTH_SHORT).show()
        } else {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(SharedLinks.EXTRA, text),
            )
        }
        finish()
    }
}

/** Opens a shared link inside the app (called by [MainActivity] onCreate / onNewIntent). */
object SharedLinks {
    const val EXTRA = "shared_text"

    fun consume(a: AppCompatActivity, intent: Intent?) {
        val text = intent?.getStringExtra(EXTRA) ?: return
        intent.removeExtra(EXTRA)
        when (val l = SharedLinkParser.parse(text)) {
            is SharedLink.Video -> {
                val v = stub(l.url)
                if (l.short) ShortsNav.open(a, listOf(v.copy(shortForm = true)), 0)
                else {
                    if (l.startSec > 0) Playback.requestStart(v.url, l.startSec * 1000L)
                    WatchNav.open(a, v)
                }
            }
            is SharedLink.Playlist -> a.startActivity(SeriesActivity.intent(a, l.url, "", null))
            is SharedLink.Channel -> a.openChannel(l.url, "", null)
            SharedLink.PrivateList -> Toast.makeText(a, "ลิงก์นี้เป็นรายการส่วนตัวของบัญชี เปิดในแอปนี้ไม่ได้", Toast.LENGTH_LONG).show()
            SharedLink.Unsupported -> Toast.makeText(a, "แอปนี้เปิดลิงก์นี้ไม่ได้", Toast.LENGTH_SHORT).show()
        }
    }

    /** Title, channel and pictures are filled in by Playback.open from the stream info. */
    fun stub(url: String) = VideoItem(
        url = url, title = "", channel = "", channelUrl = null, thumb = null, avatar = null, durationSec = 0, views = -1,
        age = "", live = false, upcoming = false, members = false, scheduledEpochMs = 0,
    )
}
