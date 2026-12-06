package com.bear.ytclassic

import android.view.View
import androidx.fragment.app.Fragment
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fills the เกี่ยวข้องที่สุด row (6.3.7). ⋮ = the normal video menu + ไม่สนใจ / ไม่แนะนำช่องนี้ (the Home
 * [HiddenRecs] actions): the card leaves at once, the row refills from the remaining candidates, and a
 * 6 s เลิกทำ snackbar brings it back.
 */
class SubsRelevantRow(private val fragment: Fragment, val adapter: RelevantRowAdapter) {
    private var input = SubsRelevant.Input(emptyList(), emptySet(), emptyMap())
    private val hiddenUrls = HashSet<String>()
    private val hiddenChannels = HashSet<String>()

    /** 6.3.9: a channel group is picked; the row stays an "all channels" section, so it is hidden. */
    var groupView = false

    suspend fun load(feed: List<VideoItem>) {
        input = withContext(Dispatchers.IO) { runCatching { Recommender.subsCandidates(feed) }.getOrDefault(input) }
        render()
    }

    /** Re-pick (after a hide / undo, or when the settings switch changed). */
    fun render() {
        adapter.progress = input.progress
        val list = SubsRelevant.pick(input.cands, System.currentTimeMillis(), input::seen, hiddenUrls, hiddenChannels)
        adapter.set(list, Prefs.showRelevantRow && !groupView)
    }

    fun menu(anchor: View, v: VideoItem) = anchor.showVideoMenu(v, listOf(
        "ไม่สนใจ" to { notInterested(v) },
        "ไม่แนะนำช่องนี้" to { hideChannel(v) },
    ))

    private fun notInterested(v: VideoItem) {
        hiddenUrls += v.url; render()
        io { HiddenRecs.hideVideo(v.url, Recommender.channelKey(v)) }
        undoBar("ซ่อนวิดีโอนี้แล้ว") {
            hiddenUrls -= v.url; render()
            io { HiddenRecs.undo(v.url, HiddenRecs.VIDEO) }
        }
    }

    private fun hideChannel(v: VideoItem) {
        val key = Recommender.channelKey(v)
        hiddenChannels += key; render()
        io { HiddenRecs.hideChannel(key) }
        undoBar("จะไม่แนะนำ ${v.channel.ifBlank { "ช่องนี้" }} อีก") {
            hiddenChannels -= key; render()
            io { HiddenRecs.undo(key, HiddenRecs.CHANNEL) }
        }
    }

    private fun undoBar(text: String, undo: () -> Unit) {
        val root = fragment.view ?: return
        val bar = Snackbar.make(root, text, SubsRelevant.UNDO_MS).setAction("เลิกทำ") { undo() }
        fragment.activity?.findViewById<View>(R.id.bottomNav)?.let { bar.anchorView = it }
        bar.show()
    }

    private fun io(block: () -> Unit) {
        scope.launch { runCatching(block) }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)) // hide then undo, in order
    }
}
