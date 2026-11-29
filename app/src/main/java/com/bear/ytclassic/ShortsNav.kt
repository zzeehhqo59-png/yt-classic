package com.bear.ytclassic

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent

/** Holds the list / start index / optional pager for a Shorts open (avoids a huge Intent). */
object ShortsSession {
    data class Snapshot(val items: List<VideoItem>, val index: Int, val pager: Pager?)

    var items: List<VideoItem> = emptyList()
        private set
    var index: Int = 0
        private set
    var pager: Pager? = null
        private set
    var pending: Boolean = false
        private set

    fun start(items: List<VideoItem>, index: Int, pager: Pager?) {
        val list = ShortsLogic.dedupe(items)
        this.items = list
        this.index = ShortsLogic.startIndex(list, items.getOrNull(index)?.url, index)
        this.pager = pager
        pending = list.isNotEmpty()
    }

    /** Consume a freshly opened session once. Items stay available for configuration changes. */
    fun take(): Snapshot? {
        if (!pending || items.isEmpty()) return null
        pending = false
        return current()
    }

    fun current(): Snapshot? = if (items.isEmpty()) null else Snapshot(items, index, pager)
}

object ShortsNav {
    fun open(ctx: Context, items: List<VideoItem>, index: Int, pager: Pager? = null) {
        val list = ShortsLogic.dedupe(items)
        val seed = when {
            list.isNotEmpty() -> list
            else -> items.filter { it.kind == 0 }.ifEmpty { items.getOrNull(index)?.let { listOf(it) } ?: emptyList() }
        }
        if (seed.isEmpty()) return
        ShortsSession.start(seed, index, pager)
        val act = ctx.activityOrNull()
        if (act is MainActivity && Prefs.showShortsTab) {
            act.openShortsInTab()
        } else {
            ctx.startActivity(Intent(ctx, ShortsActivity::class.java))
        }
    }
}

internal fun Context.activityOrNull(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
