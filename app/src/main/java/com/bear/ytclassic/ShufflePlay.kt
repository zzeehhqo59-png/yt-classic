package com.bear.ytclassic

import kotlin.random.Random

/** 6.3.9 "สุ่มเล่น": start a queue at a random playable item with shuffle on. */
object ShufflePlay {
    /** Pure: index of a random playable item (-1 = none). */
    fun startIndex(playable: List<Boolean>, rng: Random = Random.Default): Int {
        val idx = playable.indices.filter { playable[it] }
        return if (idx.isEmpty()) -1 else idx[rng.nextInt(idx.size)]
    }

    fun start(list: List<VideoItem>, title: String?): VideoItem? {
        val i = startIndex(list.map { PlayQueue.isPlayable(it) })
        if (i < 0) return null
        val first = PlayQueue.start(list, i, title) ?: return null
        if (!PlayQueue.shuffled) PlayQueue.toggleShuffle()
        return first
    }
}
