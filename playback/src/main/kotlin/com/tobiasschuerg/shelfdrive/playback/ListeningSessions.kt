package com.tobiasschuerg.shelfdrive.playback

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.content.edit
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.tobiasschuerg.shelfdrive.api.Chapter
import com.tobiasschuerg.shelfdrive.api.DeviceInfo
import com.tobiasschuerg.shelfdrive.api.PlayRequest
import com.tobiasschuerg.shelfdrive.api.PlaybackSession
import com.tobiasschuerg.shelfdrive.data.DataGraph
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** A title ready to play: a listening session on the server, or a downloaded snapshot while offline. */
data class OpenSession(
    val id: MediaId.Playable,
    val session: PlaybackSession,
    val isServerSession: Boolean,
    val startPositionMs: Long,
) {
    val durationMs: Long get() = (session.duration * 1000).toLong()
    val chapters: List<Chapter> get() = session.chapters

    fun chapterAt(positionMs: Long): Int = chapters.indexOfLast { it.start * 1000 <= positionMs }
}

class ListeningSessions(
    private val context: Context,
    private val data: DataGraph,
    private val downloads: Downloads,
) {

    private val open = ConcurrentHashMap<String, OpenSession>()

    operator fun get(mediaId: String?): OpenSession? = mediaId?.let { open[it] }

    /** Starts a listening session on the server, falling back to the download when the server can't be reached. */
    suspend fun open(id: MediaId.Playable): OpenSession {
        val offline = downloads.offlineSession(id)
        val server = try {
            data.api.play(id.itemId, id.episodeId, playRequest())
        } catch (e: IOException) {
            offline ?: throw e
            null
        }
        val session = server ?: offline!!
        return OpenSession(id, session, server != null, resumePositionMs(id, server)).also { open[id.asString()] = it }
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
            .setUri(Uri.parse("$SCHEME://play/${open.id.asString()}"))
            .setMediaMetadata(metadata)
            .build()
    }

    private suspend fun resumePositionMs(id: MediaId.Playable, server: PlaybackSession?): Long {
        val repo = data.repository
        val pending = repo.pendingProgress(id.itemId, id.episodeId)
        val known = repo.progressOf(id.itemId, id.episodeId)
        val (seconds, finished, duration) = when {
            // Not synced yet, so newer than anything the server knows
            pending != null -> Triple(pending.currentTime, pending.isFinished, pending.duration)
            server != null -> Triple(server.currentTime, known?.isFinished == true, server.duration)
            known != null -> Triple(known.currentTime, known.isFinished, known.duration)
            else -> Triple(0.0, false, 0.0)
        }
        // Start finished titles from the beginning instead of right at the end
        if (finished || (duration > 0 && duration - seconds < RESTART_THRESHOLD_SECONDS)) return 0
        return (seconds * 1000).toLong()
    }

    private fun playRequest() = PlayRequest(
        deviceInfo = DeviceInfo(
            deviceId = data.accounts.deviceId,
            clientName = "ShelfDrive",
            clientVersion = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "dev",
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            sdkVersion = Build.VERSION.SDK_INT,
        ),
        supportedMimeTypes = SUPPORTED_MIME_TYPES,
    )

    companion object {
        const val SCHEME = "shelfdrive"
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

    fun save(id: MediaId.Playable, positionMs: Long) = prefs.edit {
        putString("media_id", id.asString())
        putLong("position", positionMs)
    }

    fun clear() = prefs.edit { clear() }
}
