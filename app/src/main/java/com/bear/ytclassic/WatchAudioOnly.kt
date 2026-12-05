package com.bear.ytclassic

import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil3.load
import com.google.android.exoplayer2.ui.StyledPlayerView
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * 6.3.8 audio-only button on the watch player's top bar: shown for news clips only (Settings > ข่าว),
 * and while audio-only is on so it can always be turned back. A tap toggles; no long-press.
 */
class WatchAudioOnly(private val a: AppCompatActivity, private val button: ImageButton) {
    fun setup() {
        button.setOnClickListener {
            val on = !Playback.audioOnly.value
            Playback.setAudioOnly(on)
            Toast.makeText(a, if (on) "ฟังเสียงอย่างเดียว" else "แสดงภาพวิดีโอ", Toast.LENGTH_SHORT).show()
        }
        a.lifecycleScope.launch {
            combine(Playback.newsNow, Playback.audioOnly) { news, on -> news to on }.collect { (news, on) ->
                button.visibility = if ((news && NewsPrefs.audioButton) || on) View.VISIBLE else View.GONE
                button.setColorFilter(if (on) 0xFFFF4E45.toInt() else 0xFFFFFFFF.toInt())
                button.contentDescription = if (on) "แสดงภาพวิดีโอ" else "ฟังเสียงอย่างเดียว"
            }
        }
    }
}

/** The video's thumbnail in place of the picture while audio-only is on (never takes touches). */
object AudioOnlyArt {
    private const val TAG = "audio_only_art"
    fun attach(a: AppCompatActivity, view: StyledPlayerView) {
        val frame = view.overlayFrameLayout ?: return
        if (frame.findViewWithTag<View>(TAG) != null) return
        val img = ImageView(a).apply {
            tag = TAG
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFF000000.toInt())
            visibility = View.GONE
            isClickable = false; isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        frame.addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        a.lifecycleScope.launch {
            combine(Playback.audioOnly, Playback.state) { on, st -> on to st.item?.thumb }.distinctUntilChanged().collect { (on, thumb) ->
                img.visibility = if (on) View.VISIBLE else View.GONE
                if (on && thumb != null) img.load(thumb) else img.setImageDrawable(null)
            }
        }
    }
}
