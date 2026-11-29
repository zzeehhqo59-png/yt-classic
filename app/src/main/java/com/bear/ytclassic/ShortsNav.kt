package com.bear.ytclassic

import android.content.Context
import android.content.Intent

/** Holds the list / start index / optional pager for [ShortsActivity] (avoids a huge Intent). */
object ShortsSession {
    var items: List<VideoItem> = emptyList()
        private set
    var index: Int = 0
        private set
    var pager: Pager? = null
        private set

    fun start(items: List<VideoItem>, index: Int, pager: Pager?) {
        val list = ShortsLogic.dedupe(items)
        this.items = list
        this.index = ShortsLogic.startIndex(list, items.getOrNull(index)?.url, index)
        this.pager = pager
    }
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
        ctx.startActivity(Intent(ctx, ShortsActivity::class.java))
    }
}
