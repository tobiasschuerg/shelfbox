package com.tobiasschuerg.shelfbox.ui

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.cast.Cast
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.SessionError
import androidx.media3.session.SessionToken
import com.tobiasschuerg.shelfbox.playback.ListeningSessions
import com.tobiasschuerg.shelfbox.playback.MediaId
import com.tobiasschuerg.shelfbox.playback.OpenSession
import com.tobiasschuerg.shelfbox.playback.PlaybackGraph
import com.tobiasschuerg.shelfbox.playback.PlaybackService
import com.tobiasschuerg.shelfbox.playback.PlayerCommands
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await

/**
 * Connects the phone and TV UI to [PlaybackService], the same way Android Auto does, and mirrors the player state
 * into Compose state.
 */
@OptIn(UnstableApi::class)
@Stable
class MediaConnection(private val context: Context) {

    var browser: MediaBrowser? by mutableStateOf(null)
        private set

    var hasItem by mutableStateOf(false)
        private set
    var mediaId by mutableStateOf<String?>(null)
        private set
    var metadata by mutableStateOf(MediaMetadata.EMPTY)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var isBuffering by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var sleepEndsAt by mutableStateOf<Long?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Whether the player was in an error state at the last update. */
    private var playerFailed = false

    /** Name of the Cast device playback runs on, null while it plays on the phone. */
    var castDevice by mutableStateOf<String?>(null)
        private set

    private val sessions: ListeningSessions get() = PlaybackGraph.get(context).sessions

    /** The open session of the current title, with chapters. */
    val currentSession: OpenSession? get() = sessions[mediaId]

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = update(player)
    }

    suspend fun connect() {
        if (browser != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val connected = MediaBrowser.Builder(context, token)
            .setListener(object : MediaBrowser.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    sleepEndsAt = extras.getLong(PlayerCommands.EXTRA_SLEEP_ENDS_AT, 0).takeIf { it > 0 }
                }

                override fun onError(controller: MediaController, sessionError: SessionError) {
                    error = sessionError.message
                }
            })
            .buildAsync()
            .await()
        connected.addListener(listener)
        browser = connected
        update(connected)
        sleepEndsAt = connected.sessionExtras.getLong(PlayerCommands.EXTRA_SLEEP_ENDS_AT, 0).takeIf { it > 0 }
    }

    /** Keeps [positionMs] current, the player only reports jumps. Runs until cancelled, only needed while visible. */
    suspend fun followPosition() {
        while (true) {
            browser?.let { positionMs = it.currentPosition }
            delay(500)
        }
    }

    fun release() {
        browser?.removeListener(listener)
        browser?.release()
        browser = null
    }

    /** Lists loaded before, shown right away when coming back to them. */
    private val lastChildren = HashMap<String, List<MediaItem>>()

    fun lastChildren(parentId: String): List<MediaItem>? = lastChildren[parentId]

    suspend fun children(parentId: String): List<MediaItem> {
        val browser = browser ?: return emptyList()
        val result = browser.getChildren(parentId, 0, Int.MAX_VALUE, null).await()
        if (result.resultCode < 0) throw IllegalStateException(result.sessionError?.message ?: "Error ${result.resultCode}")
        return result.value.orEmpty().also { lastChildren[parentId] = it }
    }

    fun play(item: MediaItem) {
        val browser = browser ?: return
        error = null
        // List items carry the list they are in, compare the titles
        if (MediaId.parse(item.mediaId) == mediaId?.let(MediaId::parse)) {
            browser.play()
            return
        }
        // With the metadata of the list, so title and cover are there while the service opens the session
        browser.setMediaItem(MediaItem.Builder().setMediaId(item.mediaId).setMediaMetadata(item.mediaMetadata).build())
        browser.prepare()
        browser.play()
        // The listener is only called later, the player screen would close itself without an item
        update(browser)
    }

    fun togglePlay() {
        val browser = browser ?: return
        if (browser.isPlaying) browser.pause() else browser.play()
    }

    fun seekTo(positionMs: Long) {
        browser?.seekTo(positionMs)
        this.positionMs = positionMs
    }

    fun skipBack() = browser?.seekBack()
    fun skipForward() = browser?.seekForward()
    fun previousChapter() = browser?.sendCustomCommand(PlayerCommands.PREVIOUS_CHAPTER, Bundle.EMPTY)
    fun nextChapter() = browser?.sendCustomCommand(PlayerCommands.NEXT_CHAPTER, Bundle.EMPTY)

    fun setSleepTimer(minutes: Int) {
        browser?.sendCustomCommand(PlayerCommands.SET_SLEEP, Bundle().apply { putInt(PlayerCommands.ARG_MINUTES, minutes) })
    }

    private fun update(player: Player) {
        hasItem = player.currentMediaItem != null
        mediaId = player.currentMediaItem?.mediaId
        metadata = player.mediaMetadata
        isPlaying = player.isPlaying
        isBuffering = player.playbackState == Player.STATE_BUFFERING
        positionMs = player.currentPosition
        durationMs = player.duration.takeIf { it > 0 } ?: metadata.durationMs ?: 0
        speed = player.playbackParameters.speed
        val playerError = player.playerError
        if (playerError != null) {
            error = playerError.message
        } else if (playerFailed) {
            // Playing again after a retry. Errors the service sent stay, they are not about the player
            error = null
        }
        playerFailed = playerError != null
        castDevice = if (player.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE) {
            Cast.getSingletonInstance(context).currentCastSession?.castDevice?.friendlyName ?: ""
        } else {
            null
        }
    }
}
