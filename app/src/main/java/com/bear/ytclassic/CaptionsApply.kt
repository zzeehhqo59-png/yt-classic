package com.bear.ytclassic

import android.util.TypedValue
import com.google.android.exoplayer2.ui.CaptionStyleCompat
import com.google.android.exoplayer2.ui.SubtitleView

/** Applies [Prefs] caption style to an ExoPlayer 2.19.1 [SubtitleView]. */
object CaptionsApply {
    fun applyTo(view: SubtitleView?) {
        view ?: return
        val s = Captions.styleSpec(Prefs.ccBg)
        view.setStyle(
            CaptionStyleCompat(s.foreground, s.background, s.window, s.edgeType, s.edgeColor, null),
        )
        view.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, Captions.fontSp(Prefs.ccFontSize))
        view.setApplyEmbeddedStyles(false)
        view.setApplyEmbeddedFontSizes(false)
        view.setBottomPaddingFraction(Captions.bottomPad(Prefs.ccPos))
        padLeft(view)
        view.post { padLeft(view) }
    }

    private fun padLeft(view: SubtitleView) {
        val w = view.width
        if (w <= 0) return
        val left = (w * Captions.leftPadFraction(Prefs.ccPos)).toInt()
        if (view.paddingLeft != left || view.paddingRight != 0) {
            view.setPadding(left, view.paddingTop, 0, view.paddingBottom)
        }
    }
}
