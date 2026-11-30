package com.bear.ytclassic

import android.content.Context
import android.widget.Toast

/** Shared toasts + open-if-idle behavior for เล่นถัดไป / เพิ่มลงในคิว. */
fun queueIsPlaying(): Boolean = Playback.state.value.item != null

fun Context.queuePlayNext(v: VideoItem) {
    when (PlayQueue.playNext(v, queueIsPlaying())) {
        QueueAdd.Rejected -> Unit
        QueueAdd.Already -> Toast.makeText(this, "อยู่ในคิวแล้ว", Toast.LENGTH_SHORT).show()
        QueueAdd.Started -> { Toast.makeText(this, "เริ่มเล่นแล้ว", Toast.LENGTH_SHORT).show(); openVideo(v) }
        QueueAdd.Inserted -> Toast.makeText(this, "จะเล่นถัดไป", Toast.LENGTH_SHORT).show()
        QueueAdd.Appended -> Toast.makeText(this, "เพิ่มลงในคิวแล้ว", Toast.LENGTH_SHORT).show()
    }
}

fun Context.queueAdd(v: VideoItem) {
    when (PlayQueue.add(v, queueIsPlaying())) {
        QueueAdd.Rejected -> Unit
        QueueAdd.Already -> Toast.makeText(this, "อยู่ในคิวแล้ว", Toast.LENGTH_SHORT).show()
        QueueAdd.Started -> { Toast.makeText(this, "เริ่มเล่นแล้ว", Toast.LENGTH_SHORT).show(); openVideo(v) }
        QueueAdd.Inserted -> Toast.makeText(this, "จะเล่นถัดไป", Toast.LENGTH_SHORT).show()
        QueueAdd.Appended -> Toast.makeText(this, "เพิ่มลงในคิวแล้ว", Toast.LENGTH_SHORT).show()
    }
}
