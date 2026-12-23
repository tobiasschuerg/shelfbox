package com.tobiasschuerg.shelfbox.playback

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import com.tobiasschuerg.shelfbox.api.AbsHttpException
import com.tobiasschuerg.shelfbox.api.SyncRequest
import com.tobiasschuerg.shelfbox.data.DataGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Keeps the server's listening session up to date while playing, closes it when another title starts, and
 * queues progress for later when the server can't be reached. Also shows the current chapter in the metadata.
 */
class ProgressSync(
    private val player: Player,
    private val sessions: ListeningSessions,
    private val data: DataGraph,
    private val lastPlayed: LastPlayed,
    private val scope: CoroutineScope,
    /** Outlives the service, so the final sync still goes out after it is destroyed. */
    private val sendScope: CoroutineScope,
    private val onFinished: (OpenSession) -> Unit = {},
) : Player.Listener {

    private var current: OpenSession? = null
    private var listenedMs = 0L
    private var playingSince = 0L
    private var lastSyncAt = 0L

    /** Position in [current], still known when the player already moved on to another title. */
    private var lastPosition = 0L
    private var chapterIndex = -1
    private var ticker: Job? = null

    init {
        player.addListener(this)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = onItemChanged()

    override fun onTimelineChanged(timeline: Timeline, reason: Int) = onItemChanged()

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) {
            playingSince = SystemClock.elapsedRealtime()
            startTicker()
        } else {
            accumulateListened()
            ticker?.cancel()
            sync(final = false)
        }
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        updateChapter()
        if (reason == Player.DISCONTINUITY_REASON_SEEK) lastPlayed()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState != Player.STATE_ENDED) return
        val session = current ?: return
        accumulateListened()
        val snapshot = Snapshot(session, session.durationMs, takeListened())
        lastPlayed.save(session.id, session.durationMs, finished = true)
        sendScope.launch {
            send(snapshot, final = true)
            data.repository.markFinished(session.id.itemId, session.id.episodeId, true)
        }
        onFinished(session)
        sessions.forget(session)
        current = null
    }

    /** Picks up a listening session opened for the title that already plays, e.g. one joined on a Cast device. */
    fun refresh() = onItemChanged()

    /** Closes the open session, e.g. when the service shuts down. */
    fun release() {
        player.removeListener(this)
        ticker?.cancel()
        accumulateListened()
        sync(final = true)
        current?.let(sessions::forget)
        current = null
    }

    private fun onItemChanged() {
        val next = sessions[player.currentMediaItem?.mediaId]
        if (next === current) return
        accumulateListened()
        current?.let { previous ->
            val snapshot = Snapshot(previous, lastPosition, takeListened())
            sendScope.launch { send(snapshot, final = true) }
            sessions.forget(previous)
        }
        current = next
        listenedMs = 0
        chapterIndex = -1
        // Otherwise switching again right away would report the position of the title before as this one's
        lastPosition = if (next != null) player.currentPosition else 0
        if (next != null) {
            lastPlayed.save(next.id, lastPosition)
            updateChapter()
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                lastPosition = player.currentPosition
                updateChapter()
                if (SystemClock.elapsedRealtime() - lastSyncAt >= SYNC_INTERVAL_MS) {
                    accumulateListened()
                    sync(final = false)
                }
            }
        }
    }

    private fun accumulateListened() {
        if (playingSince > 0) {
            listenedMs += SystemClock.elapsedRealtime() - playingSince
            playingSince = if (player.isPlaying) SystemClock.elapsedRealtime() else 0
        }
    }

    private fun takeListened() = listenedMs.also { listenedMs = 0 }

    private fun lastPlayed() {
        val session = current ?: return
        lastPosition = player.currentPosition
        lastPlayed.save(session.id, lastPosition)
    }

    private fun sync(final: Boolean) {
        val session = current ?: return
        lastPosition = player.currentPosition
        lastSyncAt = SystemClock.elapsedRealtime()
        val snapshot = Snapshot(session, lastPosition, takeListened())
        lastPlayed.save(session.id, lastPosition)
        sendScope.launch { send(snapshot, final) }
    }

    private suspend fun send(snapshot: Snapshot, final: Boolean) = withContext(Dispatchers.IO) {
        val session = snapshot.session
        val id = session.id
        val currentTime = snapshot.positionMs / 1000.0
        val duration = session.session.duration
        val finished = duration > 0 && duration - currentTime < 1.0
        data.repository.updateLocalProgress(id.itemId, id.episodeId, currentTime, duration, finished)
        val serverSessionId = session.serverSessionId
        if (serverSessionId != null) {
            try {
                val sync = SyncRequest(currentTime, snapshot.listenedMs / 1000.0, duration)
                data.repository.sendingProgress(id.itemId, id.episodeId) {
                    if (final) data.api.closeSession(serverSessionId, sync) else data.api.syncSession(serverSessionId, sync)
                }
                return@withContext
            } catch (e: IOException) {
                // AbsHttpException 404: the server dropped the session, keep the progress anyway
                Log.w(TAG, "Session sync failed (${(e as? AbsHttpException)?.code}), queueing progress", e)
            }
        }
        data.repository.queueProgress(id.itemId, id.episodeId, currentTime, duration, finished)
        data.scheduleProgressSync()
    }

    /** Puts the current chapter title into the metadata so the car display shows it. */
    private fun updateChapter() {
        val session = current ?: return
        if (session.chapters.size < 2) return
        val index = session.chapterAt(player.currentPosition)
        if (index == chapterIndex || index < 0) return
        chapterIndex = index
        val itemIndex = player.currentMediaItemIndex
        val item = player.currentMediaItem ?: return
        val chapter = session.chapters[index].title.ifBlank { "${index + 1}/${session.chapters.size}" }
        val metadata = item.mediaMetadata.buildUpon()
            .setArtist(chapter)
            .setSubtitle(chapter)
            .setAlbumTitle(session.session.displayAuthor)
            .build()
        if (player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
            player.replaceMediaItem(itemIndex, item.buildUpon().setMediaMetadata(metadata).build())
        }
    }

    private data class Snapshot(val session: OpenSession, val positionMs: Long, val listenedMs: Long)

    private companion object {
        const val TAG = "ProgressSync"
        const val TICK_MS = 1_000L
        const val SYNC_INTERVAL_MS = 15_000L
    }
}
