package com.bear.ytclassic

import android.util.TypedValue
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.text.CueGroup
import com.google.android.exoplayer2.ui.CaptionStyleCompat
import com.google.android.exoplayer2.ui.SubtitleView
import java.lang.ref.WeakReference

/**
 * Applies [Prefs] caption style and placement to an ExoPlayer 2.19.1 [SubtitleView].
 * Stream cue line/position/size is overwritten in [onCues] so bottom-left / bottom-center / bottom-right actually apply.
 */
object CaptionsApply {
    private val views = HashMap<Player, WeakReference<SubtitleView>>()
    private val listeners = HashMap<Player, Player.Listener>()

    fun applyTo(view: SubtitleView?, player: Player? = null) {
        view ?: return
        val s = Captions.styleSpec(Prefs.ccBg)
        view.setStyle(
            CaptionStyleCompat(s.foreground, s.background, s.window, s.edgeType, s.edgeColor, null),
        )
        view.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, Captions.fontSp(Prefs.ccFontSize))
        view.setApplyEmbeddedStyles(false)
        view.setApplyEmbeddedFontSizes(false)
        // Placement comes from rewritten cues, not bottom-padding or view padding.
        view.setBottomPaddingFraction(0f)
        if (view.paddingLeft != 0 || view.paddingRight != 0) {
            view.setPadding(0, view.paddingTop, 0, view.paddingBottom)
        }
        if (player != null) attach(player, view)
    }

    fun attach(player: Player, view: SubtitleView) {
        views[player] = WeakReference(view)
        // Re-register last so we run after StyledPlayerView (which re-adds on reattach).
        listeners.remove(player)?.let { player.removeListener(it) }
        val listener = object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) {
                applyCues(player, cueGroup)
            }
        }
        listeners[player] = listener
        player.addListener(listener)
        applyCues(player, player.currentCues)
    }

    fun detach(player: Player) {
        listeners.remove(player)?.let { player.removeListener(it) }
        views.remove(player)
    }

    private fun applyCues(player: Player, group: CueGroup) {
        val view = views[player]?.get() ?: return
        val placed = group.cues.map { Captions.reposition(it, Prefs.ccPos) }
        view.setCues(placed)
        // Run again after StyledPlayerView's own listener, which also calls setCues.
        val push = Runnable { if (views[player]?.get() === view) view.setCues(placed) }
        view.post(push)
        view.postDelayed(push, 48)
    }
}
