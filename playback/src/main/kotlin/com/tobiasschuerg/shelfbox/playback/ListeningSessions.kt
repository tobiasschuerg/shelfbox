package com.tobiasschuerg.shelfbox.playback

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.tobiasschuerg.shelfbox.api.Chapter
import com.tobiasschuerg.shelfbox.api.DeviceInfo
import com.tobiasschuerg.shelfbox.api.LibraryItem
import com.tobiasschuerg.shelfbox.api.PlayRequest
import com.tobiasschuerg.shelfbox.api.PlaybackSession
import com.tobiasschuerg.shelfbox.data.DataGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * A title ready to play. The tracks usually come from the cached item, so playback can start right away, while the
 * server's listening session is opened alongside and [serverSessionId] set once it is there. It stays null offline.
 */
class OpenSession(
    val id: MediaId.Playable,
    val session: PlaybackSession,
    val startPositionMs: Long,
) {
    @Volatile
    var serverSessionId: String? = null

    val durationMs: Long get() = (session.duration * 1000).toLong()
    val chapters: List<Chapter> get() = session.chapters

    fun chapterAt(positionMs: Long): Int = chapters.indexOfLast { it.start * 1000 <= positionMs }
}

/** The server knows a different position than the one playback started at, e.g. after listening on another device. */
data class PositionCorrection(val session: OpenSession, val positionMs: Long)

class ListeningSessions(
    private val context: Context,
    private val data: DataGraph,
    private val downloads: Downloads,
    private val scope: CoroutineScope,
) {

    private val open = ConcurrentHashMap<String, OpenSession>()
    private val _corrections = MutableSharedFlow<PositionCorrection>(extraBufferCapacity = 4)

    val corrections: SharedFlow<PositionCorrection> = _corrections.asSharedFlow()

    operator fun get(mediaId: String?): OpenSession? = mediaId?.let { open[it] }

    /**
     * Opens a title. With the item cached or downloaded this returns right away and the server session follows in the
     * background, otherwise it waits for the server.
     */
    suspend fun open(id: MediaId.Playable): OpenSession {
        // Known progress, from the cache, so the start position is right without waiting for the server
        data.repository.refreshProgress()
        val local = data.repository.cachedItem(id.itemId)?.let { snapshot(it, id.episodeId) } ?: downloads.offlineSession(id)
        if (local == null) {
            val server = data.api.play(id.itemId, id.episodeId, playRequest())
            return OpenSession(id, server, resumePositionMs(id, server)).also {
                it.serverSessionId = server.id
                open[id.asString()] = it
            }
        }
        val session = OpenSession(id, local, resumePositionMs(id, null))
        open[id.asString()] = session
        scope.launch {
            val server = try {
                data.api.play(id.itemId, id.episodeId, playRequest())
            } catch (e: IOException) {
                Log.w(TAG, "Opening a listening session for $id failed, progress is kept locally", e)
                return@launch
            }
            session.serverSessionId = server.id
            val serverPosition = resumePositionMs(id, server)
            if (abs(serverPosition - session.startPositionMs) > POSITION_TOLERANCE_MS) {
                _corrections.emit(PositionCorrection(session, serverPosition))
            }
        }
        return session
    }

    fun forget(session: OpenSession) {
        open.remove(session.id.asString(), session)
    }

    fun mediaItem(open: OpenSession): MediaItem {
        val session = open.session
        val isEpisode = open.id is MediaId.Episode
        val metadata = MediaMetadata.Builder()
            .setTitle(session.displayTitle)
            .setDisplayTitle(session.displayTitle)
            .setArtist(session.displayAuthor)
            .setAlbumTitle(session.displayAuthor)
            .setArtworkUri(CoverProvider.uri(context, open.id.itemId))
            .setDurationMs(open.durationMs)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(if (isEpisode) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE else MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
            .build()
        return MediaItem.Builder()
            .setMediaId(open.id.asString())
            .setUri("$SCHEME://play/${open.id.asString()}".toUri())
            .setMediaMetadata(metadata)
            .build()
    }

    /** Whether [id] was played to the end, or so close to it that playing it again would start over. */
    suspend fun isPlayedToEnd(id: MediaId.Playable): Boolean {
        data.repository.refreshProgress()
        return knownProgress(id, server = null).isAtEnd
    }

    private suspend fun resumePositionMs(id: MediaId.Playable, server: PlaybackSession?): Long {
        val known = knownProgress(id, server)
        // Start finished titles from the beginning instead of right at the end
        return if (known.isAtEnd) 0 else (known.seconds * 1000).toLong()
    }

    private suspend fun knownProgress(id: MediaId.Playable, server: PlaybackSession?): KnownProgress {
        val repo = data.repository
        val pending = repo.pendingProgress(id.itemId, id.episodeId)
        val known = repo.progressOf(id.itemId, id.episodeId)
        return when {
            // Not synced yet, so newer than anything the server knows
            pending != null -> KnownProgress(pending.currentTime, pending.isFinished, pending.duration)
            server != null -> KnownProgress(server.currentTime, known?.isFinished == true, server.duration)
            known != null -> KnownProgress(known.currentTime, known.isFinished, known.duration)
            // Never started, or the progress isn't known yet
            else -> KnownProgress(0.0, false, 0.0)
        }
    }

    private class KnownProgress(val seconds: Double, val finished: Boolean, val duration: Double) {
        val isAtEnd: Boolean get() = finished || (duration > 0 && duration - seconds < RESTART_THRESHOLD_SECONDS)
    }

    private fun playRequest() = PlayRequest(
        deviceInfo = DeviceInfo(
            deviceId = data.accounts.deviceId,
            clientName = "ShelfBox",
            clientVersion = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "dev",
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            sdkVersion = Build.VERSION.SDK_INT,
        ),
        supportedMimeTypes = SUPPORTED_MIME_TYPES,
    )

    companion object {
        const val SCHEME = "shelfbox"
        const val LOCAL_SESSION_ID = "local"
        private const val TAG = "ListeningSessions"
        private const val POSITION_TOLERANCE_MS = 3_000L

        /** What the server's play endpoint would return, built from an expanded item. Null without audio. */
        fun snapshot(item: LibraryItem, episodeId: String?): PlaybackSession? {
            val metadata = item.media.metadata
            val episode = episodeId?.let { id -> item.media.episodes.firstOrNull { it.id == id } ?: return null }
            val tracks = if (episode != null) listOfNotNull(episode.audioTrack) else item.media.tracks
            if (tracks.isEmpty()) return null
            return PlaybackSession(
                id = LOCAL_SESSION_ID,
                libraryItemId = item.id,
                episodeId = episode?.id,
                libraryId = item.libraryId,
                mediaType = item.mediaType,
                displayTitle = episode?.title ?: metadata.title,
                displayAuthor = if (episode != null) metadata.title else metadata.displayAuthor,
                duration = episode?.duration?.takeIf { it > 0 } ?: tracks.sumOf { it.duration },
                chapters = episode?.chapters ?: item.media.chapters,
                audioTracks = tracks,
            )
        }

        private const val RESTART_THRESHOLD_SECONDS = 10
        private val SUPPORTED_MIME_TYPES = listOf(
            "audio/flac", "audio/mpeg", "audio/mp4", "audio/ogg", "audio/aac", "audio/x-m4a", "audio/webm", "audio/wav",
        )
    }
}

/** The title played last, for playback resumption when the car connects. */
class LastPlayed(context: Context) {
    private val prefs = context.getSharedPreferences("last_played", Context.MODE_PRIVATE)

    val mediaId: MediaId.Playable? get() = prefs.getString("media_id", null)?.let(MediaId::parse) as? MediaId.Playable

    val positionMs: Long get() = prefs.getLong("position", 0)

    /**
     * Whether it was played to the end, so resuming continues with what comes after it. Kept here because the
     * progress loaded after a restart may not know yet that it ended.
     */
    val finished: Boolean get() = prefs.getBoolean("finished", false)

    fun save(id: MediaId.Playable, positionMs: Long, finished: Boolean = false) = prefs.edit {
        putString("media_id", id.asString())
        putLong("position", positionMs)
        putBoolean("finished", finished)
    }

    fun clear() = prefs.edit { clear() }
}

/** The library folder something was played from last, offered as a shortcut since Android Auto always starts at the top. */
class LastFolder(context: Context) {
    private val prefs = context.getSharedPreferences("last_folder", Context.MODE_PRIVATE)

    fun get(): Triple<MediaId, String, String?>? {
        val id = prefs.getString("media_id", null)?.let(MediaId::parse) ?: return null
        val title = prefs.getString("title", null) ?: return null
        return Triple(id, title, prefs.getString("artwork", null))
    }

    fun save(id: MediaId, title: String, artwork: String?) = prefs.edit {
        putString("media_id", id.asString())
        putString("title", title)
        putString("artwork", artwork)
    }

    fun clear() = prefs.edit { clear() }
}
