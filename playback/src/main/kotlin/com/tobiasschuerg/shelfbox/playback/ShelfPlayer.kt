package com.tobiasschuerg.shelfbox.playback

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.tobiasschuerg.shelfbox.data.Settings

/**
 * Adds audiobook behaviour on top of ExoPlayer:
 * - next / previous (steering wheel buttons) skip back and forward like the skip buttons
 * - [nextChapter] / [previousChapter] jump between chapters
 * - skip intervals follow the settings
 * - smart rewind after a longer pause
 */
@OptIn(UnstableApi::class)
class ShelfPlayer(
    private val player: Player,
    private val sessions: ListeningSessions,
    private val settings: Settings,
) : ForwardingSimpleBasePlayer(player) {

    private var pausedAt = 0L

    /**
     * Set while the next title loads after one ended. Play requests then wait for it, instead of restarting the
     * ended title like media3 does.
     */
    @Volatile
    var advancing = false

    /**
     * Asked when play is pressed on a title that ended, e.g. after continuing with the next episode failed offline.
     * Returns true when it continues with something else, otherwise the ended title restarts.
     */
    var continueAfterEnd: () -> Boolean = { false }

    /** Whether a play request on an ended title is taken care of, instead of restarting it. */
    private fun continuesAfterEnd() = advancing || continueAfterEnd()

    override fun getState(): State {
        val state = super.getState()
        val playback = settings.playback.value
        val builder = state.buildUpon()
            .setSeekBackIncrementMs(playback.skipBackSeconds * 1000L)
            .setSeekForwardIncrementMs(playback.skipForwardSeconds * 1000L)
        if (player.currentMediaItem != null) {
            builder.setAvailableCommands(
                state.availableCommands.buildUpon()
                    .addAll(
                        COMMAND_SEEK_BACK,
                        COMMAND_SEEK_FORWARD,
                        COMMAND_SEEK_TO_NEXT,
                        COMMAND_SEEK_TO_PREVIOUS,
                        COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    )
                    .build(),
            )
        }
        return builder.build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady && !player.playWhenReady) {
            if (player.playbackState != STATE_ENDED) {
                smartRewind()
            } else if (!continuesAfterEnd()) {
                player.seekTo(0)
            }
        } else if (!playWhenReady && player.playWhenReady) {
            pausedAt = SystemClock.elapsedRealtime()
        }
        return super.handleSetPlayWhenReady(playWhenReady)
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        // media3 seeks to the start before playing an ended title
        if (player.playbackState == STATE_ENDED && seekCommand == COMMAND_SEEK_TO_DEFAULT_POSITION && continuesAfterEnd()) {
            return Futures.immediateVoidFuture()
        }
        val position = player.currentPosition
        val playback = settings.playback.value
        when (seekCommand) {
            COMMAND_SEEK_BACK -> seekWithinItem(position - playback.skipBackSeconds * 1000L)
            COMMAND_SEEK_FORWARD -> seekWithinItem(position + playback.skipForwardSeconds * 1000L)
            // Steering wheel buttons, a short skip is what's wanted while driving, chapters have their own buttons
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> seekWithinItem(position + playback.skipForwardSeconds * 1000L)
            COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> seekWithinItem(position - playback.skipBackSeconds * 1000L)
            else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        return Futures.immediateVoidFuture()
    }

    fun hasNextChapter(): Boolean = nextChapterStart(player.currentPosition) != null

    fun hasPreviousChapter(): Boolean = previousChapterStart(player.currentPosition) != null

    /** Jumps to the next chapter, or skips forward when there is none. */
    fun nextChapter() {
        val position = player.currentPosition
        val next = nextChapterStart(position)
        if (next != null) player.seekTo(next) else seekWithinItem(position + settings.playback.value.skipForwardSeconds * 1000L)
    }

    /** Restarts the chapter or jumps to the previous one, or skips back without chapters. */
    fun previousChapter() {
        val position = player.currentPosition
        val previous = previousChapterStart(position)
        if (previous != null) player.seekTo(previous) else seekWithinItem(position - settings.playback.value.skipBackSeconds * 1000L)
    }

    private fun seekWithinItem(positionMs: Long) {
        val duration = player.duration
        val max = if (duration == C.TIME_UNSET) Long.MAX_VALUE else duration
        player.seekTo(positionMs.coerceIn(0, max))
    }

    private fun nextChapterStart(positionMs: Long): Long? {
        val chapters = sessions[player.currentMediaItem?.mediaId]?.chapters.orEmpty()
        return chapters.firstOrNull { it.start * 1000 > positionMs + CHAPTER_TOLERANCE_MS }?.let { (it.start * 1000).toLong() }
    }

    private fun previousChapterStart(positionMs: Long): Long? {
        val open = sessions[player.currentMediaItem?.mediaId] ?: return null
        val index = open.chapterAt(positionMs)
        if (index < 0) return null
        val currentStart = (open.chapters[index].start * 1000).toLong()
        // Like a CD player: restart the chapter, unless it just started
        return if (positionMs - currentStart > RESTART_CHAPTER_MS || index == 0) currentStart else (open.chapters[index - 1].start * 1000).toLong()
    }

    private fun smartRewind() {
        if (pausedAt == 0L || !settings.playback.value.smartRewind) return
        val pause = SystemClock.elapsedRealtime() - pausedAt
        pausedAt = 0L
        val rewindMs = when {
            pause < 30_000 -> 0L
            pause < 5 * 60_000 -> 5_000L
            pause < 60 * 60_000 -> 15_000L
            else -> 30_000L
        }
        if (rewindMs > 0) player.seekTo((player.currentPosition - rewindMs).coerceAtLeast(0))
    }

    private companion object {
        const val CHAPTER_TOLERANCE_MS = 1_000L
        const val RESTART_CHAPTER_MS = 3_000L
    }
}

