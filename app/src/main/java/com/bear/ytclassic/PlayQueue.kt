package com.bear.ytclassic

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.random.Random

/** Result of เล่นถัดไป / เพิ่มลงในคิว. */
enum class QueueAdd { Started, Inserted, Appended, Already, Rejected }

/**
 * One visible ordered queue with a current index. Playlist play-all fills the session
 * (reorder/remove here never writes the saved playlist); user adds go after those items,
 * except เล่นถัดไป which always inserts right after current.
 */
object PlayQueue {
    data class Snap(
        val items: List<VideoItem>,
        val index: Int,
        val title: String?,
        val repeatAll: Boolean,
        val shuffle: Boolean,
    ) {
        val size get() = items.size
        val current get() = items.getOrNull(index)
        val active get() = items.isNotEmpty()
        /** "คิว · i/n" or "Playlist · i/n". */
        fun header(): String {
            val name = title?.takeIf { it.isNotBlank() } ?: "คิว"
            if (items.isEmpty()) return "$name · 0/0"
            return "$name · ${index + 1}/${items.size}"
        }
    }

    private val items = ArrayList<VideoItem>()
    private var index = -1
    private var sessionTitle: String? = null
    private var repeatAll = false
    private var shuffle = false
    private var walk = ArrayList<Int>()
    private var walkAt = 0
    internal var rng: Random = Random.Default

    private val _snap = MutableStateFlow(Snap(emptyList(), -1, null, false, false))
    val changes: StateFlow<Snap> = _snap

    val snapshot get() = _snap.value
    val active get() = items.isNotEmpty()
    val current get() = items.getOrNull(index)
    val currentIndex get() = index
    val size get() = items.size
    val repeat get() = repeatAll
    val shuffled get() = shuffle
    val title get() = sessionTitle

    fun items(): List<VideoItem> = items.toList()
    fun upcoming(): List<VideoItem> = items.filterIndexed { i, _ -> i != index }
    /** Upcoming after the current item, list order (for older tests / callers). */
    fun extras(): List<VideoItem> = if (index < 0) items.toList() else items.drop(index + 1)

    fun isQueued(url: String) = items.any { it.url == url }

    /** Start a session from [list] at [start] (first playable on or after it). */
    fun start(list: List<VideoItem>, start: Int = 0, title: String? = null): VideoItem? {
        items.clear()
        items.addAll(list)
        sessionTitle = title
        repeatAll = false
        shuffle = false
        val i = nextPlayableIndex(list, start - 1)
        if (i < 0) { clear(); return null }
        index = i
        rebuildWalk(pinCurrent = true)
        publish()
        return list[i]
    }

    /**
     * Keep the current item as current when [url] is already in the queue; otherwise
     * put [incoming] in the current slot (upcoming stays). Unknown urls with no item are ignored.
     */
    fun onOpen(url: String, incoming: VideoItem? = null) {
        val i = items.indexOfFirst { it.url == url }
        if (i >= 0) {
            index = i
            walkAt = walk.indexOf(i).takeIf { it >= 0 } ?: 0
            publish()
            return
        }
        val v = incoming ?: return
        if (index >= 0 && items.isNotEmpty()) items[index] = v
        else { items.add(v); index = 0 }
        rebuildWalk(pinCurrent = true)
        publish()
    }

    fun playNext(v: VideoItem, playing: Boolean = index >= 0 && current != null): QueueAdd {
        if (!isPlayable(v)) return QueueAdd.Rejected
        if (!playing || items.isEmpty() || index < 0) return startAsCurrent(v)
        if (items.any { it.url == v.url }) return QueueAdd.Already
        items.add(index + 1, v)
        rebuildWalk(pinCurrent = true)
        publish()
        return QueueAdd.Inserted
    }

    fun add(v: VideoItem, playing: Boolean = index >= 0 && current != null): QueueAdd {
        if (!isPlayable(v)) return QueueAdd.Rejected
        if (!playing || items.isEmpty() || index < 0) return startAsCurrent(v)
        if (items.any { it.url == v.url }) return QueueAdd.Already
        items.add(v)
        rebuildWalk(pinCurrent = true)
        publish()
        return QueueAdd.Appended
    }

    private fun startAsCurrent(v: VideoItem): QueueAdd {
        items.clear()
        items.add(v)
        index = 0
        sessionTitle = null
        rebuildWalk(pinCurrent = true)
        publish()
        return QueueAdd.Started
    }

    fun playAt(i: Int): VideoItem? {
        if (i !in items.indices) return null
        if (!isPlayable(items[i])) return null
        index = i
        walkAt = walk.indexOf(i).takeIf { it >= 0 } ?: 0
        publish()
        return items[i]
    }

    fun removeAt(i: Int) {
        if (i !in items.indices) return
        items.removeAt(i)
        when {
            items.isEmpty() -> { index = -1; sessionTitle = null }
            i < index -> index--
            i == index -> index = index.coerceAtMost(items.lastIndex)
        }
        rebuildWalk(pinCurrent = true)
        publish()
    }

    fun removeUrl(url: String) {
        val i = items.indexOfFirst { it.url == url }
        if (i >= 0) removeAt(i)
    }

    /** Drag-reorder. Current index follows the item, not the slot. */
    fun move(from: Int, to: Int, publishChange: Boolean = true) {
        if (from !in items.indices || to !in items.indices || from == to) return
        val v = items.removeAt(from)
        items.add(to, v)
        index = when {
            index == from -> to
            from < index && to >= index -> index - 1
            from > index && to <= index -> index + 1
            else -> index
        }
        rebuildWalk(pinCurrent = true)
        if (publishChange) publish()
    }

    /** ล้างคิว: drop every item except the one playing. */
    fun clearUpcoming() {
        val cur = current ?: run { clear(); return }
        items.clear()
        items.add(cur)
        index = 0
        sessionTitle = null
        rebuildWalk(pinCurrent = true)
        publish()
    }

    /** FAB: only when something is still queued, or a named playlist session is active. */
    fun shouldShowFab(): Boolean = DlLogic.shouldShowFab(upcoming().size, sessionTitle)

    fun clear() {
        items.clear(); index = -1; sessionTitle = null
        repeatAll = false; shuffle = false
        walk.clear(); walkAt = 0
        publish()
    }

    fun toggleRepeat(): Boolean {
        repeatAll = !repeatAll
        publish()
        return repeatAll
    }

    fun toggleShuffle(): Boolean {
        shuffle = !shuffle
        rebuildWalk(pinCurrent = true)
        publish()
        return shuffle
    }

    fun peekNext(): VideoItem? {
        if (items.isEmpty() || index < 0) return null
        if (!shuffle) {
            for (i in index + 1 until items.size) if (isPlayable(items[i])) return items[i]
            if (repeatAll) {
                for (i in 0 until index) if (isPlayable(items[i])) return items[i]
                if (isPlayable(items[index])) return items[index]
            }
            return null
        }
        val n = walk.size
        if (n == 0) return null
        val last = if (repeatAll) walkAt + n else n - 1
        var k = walkAt + 1
        while (k <= last) {
            val i = walk[k % n]
            if (isPlayable(items[i]) && (i != index || (repeatAll && n == 1))) return items[i]
            k++
        }
        return null
    }

    fun peekPrev(): VideoItem? {
        if (items.isEmpty() || index < 0) return null
        if (!shuffle) {
            for (i in index - 1 downTo 0) if (isPlayable(items[i])) return items[i]
            if (repeatAll) {
                for (i in items.lastIndex downTo index + 1) if (isPlayable(items[i])) return items[i]
                if (isPlayable(items[index])) return items[index]
            }
            return null
        }
        val n = walk.size
        if (n == 0) return null
        val last = if (repeatAll) walkAt - n else 0
        var k = walkAt - 1
        while (k >= last) {
            val i = walk[Math.floorMod(k, n)]
            if (isPlayable(items[i]) && (i != index || (repeatAll && n == 1))) return items[i]
            k--
        }
        return null
    }

    private fun rebuildWalk(pinCurrent: Boolean) {
        walk = ArrayList((items.indices).toList())
        if (shuffle && walk.size > 1) {
            walk.shuffle(rng)
            if (pinCurrent && index >= 0) {
                walk.remove(index)
                walk.add(0, index)
                walkAt = 0
            } else walkAt = walk.indexOf(index).coerceAtLeast(0)
        } else {
            walkAt = index.coerceAtLeast(0)
        }
    }

    internal fun publish() {
        _snap.value = Snap(items.toList(), index, sessionTitle, repeatAll, shuffle)
    }

    fun nextPlayableIndex(list: List<VideoItem>, from: Int): Int {
        for (i in (from + 1).coerceAtLeast(0) until list.size) if (isPlayable(list[i])) return i
        return -1
    }

    fun isPlayable(v: VideoItem) = v.kind == 0 && v.unplayableBadge() == null && !v.live
}
