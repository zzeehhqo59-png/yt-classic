package com.bear.ytclassic

import com.google.android.exoplayer2.ForwardingPlayer
import com.google.android.exoplayer2.Player

/** Exposes queue next/prev to the media notification and MediaSession. */
class PlaybackButtons(player: Player) : ForwardingPlayer(player) {
    override fun isCommandAvailable(command: Int): Boolean = when (command) {
        COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> Playback.nextItem() != null
        COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
        else -> super.isCommandAvailable(command)
    }

    override fun getAvailableCommands(): Player.Commands {
        val b = super.getAvailableCommands().buildUpon()
            .add(COMMAND_SEEK_TO_PREVIOUS).add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        if (Playback.nextItem() != null) b.add(COMMAND_SEEK_TO_NEXT).add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        else b.remove(COMMAND_SEEK_TO_NEXT).remove(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        return b.build()
    }

    override fun seekToNext() { Playback.next() }
    override fun seekToNextMediaItem() { Playback.next() }
    override fun seekToPrevious() { Playback.prev() }
    override fun seekToPreviousMediaItem() { Playback.prev() }
    override fun hasNext(): Boolean = Playback.nextItem() != null
    override fun hasNextMediaItem(): Boolean = Playback.nextItem() != null
    override fun hasPrevious(): Boolean = true
    override fun hasPreviousMediaItem(): Boolean = true
}
