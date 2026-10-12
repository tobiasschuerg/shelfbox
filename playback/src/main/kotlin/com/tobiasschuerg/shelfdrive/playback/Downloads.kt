package com.tobiasschuerg.shelfdrive.playback

import android.app.Notification
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import com.tobiasschuerg.shelfdrive.api.PlaybackSession
import com.tobiasschuerg.shelfdrive.data.DataGraph
import com.tobiasschuerg.shelfdrive.data.db.DownloadEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

sealed interface DownloadState {
    data object None : DownloadState
    data class Running(val percent: Float) : DownloadState
    data object Completed : DownloadState
    data object Failed : DownloadState
}

data class DownloadedTitle(val session: PlaybackSession, val title: String, val author: String?)

/**
 * Downloads all audio tracks of a book or episode into the same cache streaming reads from, so a downloaded
 * title plays through the exact same code path, with or without network.
 */
@OptIn(UnstableApi::class)
class Downloads(
    private val context: Context,
    private val data: DataGraph,
    private val manager: DownloadManager,
    private val scope: CoroutineScope,
) {

    private val dao get() = data.database.downloads()
    private val _states = MutableStateFlow<Map<MediaId.Playable, DownloadState>>(emptyMap())

    val states: StateFlow<Map<MediaId.Playable, DownloadState>> = _states.asStateFlow()

    private val loaded = CompletableDeferred<Unit>()

    /** Waits until the states are known, at most [timeout]. */
    suspend fun awaitStates(timeout: Duration = 2.seconds) {
        withTimeoutOrNull(timeout) { loaded.await() }
    }

    init {
        manager.addListener(object : DownloadManager.Listener {
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) = refresh()
            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) = refresh()
            override fun onInitialized(downloadManager: DownloadManager) = refresh()
        })
        refresh()
        scope.launch {
            data.settings.playback.map { it.downloadOnWifiOnly }.distinctUntilChanged().collect { wifiOnly ->
                val requirements = Requirements(if (wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)
                withContext(Dispatchers.Main) { manager.requirements = requirements }
            }
        }
    }

    fun state(id: MediaId.Playable): DownloadState = _states.value[id] ?: DownloadState.None

    /**
     * @param auto downloaded by [AutoDownloadWorker], which may remove it again. Does nothing for titles that are
     * already downloaded, while a manual download keeps an auto downloaded title for good.
     */
    suspend fun download(id: MediaId.Playable, auto: Boolean = false) {
        val existing = dao.get(id.itemId, id.episodeId.orEmpty())
        if (existing != null && (auto || !existing.auto)) return
        if (existing != null) {
            dao.put(existing.copy(auto = false))
            refresh()
            return
        }
        val item = data.repository.item(id.itemId)
        val session = ListeningSessions.snapshot(item, id.episodeId) ?: throw IllegalArgumentException("Nothing to download")
        val tracks = session.audioTracks
        dao.put(
            DownloadEntity(
                itemId = id.itemId,
                episodeId = id.episodeId.orEmpty(),
                libraryId = item.libraryId,
                title = session.displayTitle.orEmpty(),
                author = session.displayAuthor,
                sessionJson = data.api.json.encodeToString(session),
                addedAt = System.currentTimeMillis(),
                auto = auto,
            ),
        )
        // Fetch the cover now, it is needed offline
        runCatching { context.contentResolver.openFileDescriptor(CoverProvider.uri(context, id.itemId), "r")?.close() }
        // The manager belongs to the main thread
        withContext(Dispatchers.Main) {
            tracks.forEach { track ->
                val request = DownloadRequest.Builder(trackDownloadId(id, track.index), Uri.parse(data.api.contentUrl(track.contentUrl).toString()))
                    .setMimeType(track.mimeType)
                    .setData(id.asString().toByteArray())
                    .build()
                manager.addDownload(request)
            }
            startService()
        }
        refresh()
    }

    suspend fun remove(id: MediaId.Playable) {
        val entity = dao.get(id.itemId, id.episodeId.orEmpty())
        val session = entity?.let { data.api.json.decodeFromString<PlaybackSession>(it.sessionJson) }
        withContext(Dispatchers.Main) {
            session?.audioTracks?.forEach { track -> manager.removeDownload(trackDownloadId(id, track.index)) }
        }
        dao.delete(id.itemId, id.episodeId.orEmpty())
        refresh()
    }

    suspend fun all(): List<DownloadEntity> = dao.all()

    /** The playback session snapshot of a fully downloaded title. */
    suspend fun offlineSession(id: MediaId.Playable): PlaybackSession? {
        if (state(id) != DownloadState.Completed) return null
        val entity = dao.get(id.itemId, id.episodeId.orEmpty()) ?: return null
        return data.api.json.decodeFromString<PlaybackSession>(entity.sessionJson)
    }

    suspend fun completed(): List<DownloadedTitle> = dao.all()
        .filter { state(MediaId.playable(it.itemId, it.episodeId.ifEmpty { null })) == DownloadState.Completed }
        .map { DownloadedTitle(data.api.json.decodeFromString(it.sessionJson), it.title, it.author) }

    fun refresh() {
        scope.launch {
            val downloads = buildMap<String, MutableList<Download>> {
                manager.downloadIndex.getDownloads().use { cursor ->
                    while (cursor.moveToNext()) {
                        val download = cursor.download
                        getOrPut(String(download.request.data)) { mutableListOf() } += download
                    }
                }
            }
            _states.value = dao.all().associate { entity ->
                val id = MediaId.playable(entity.itemId, entity.episodeId.ifEmpty { null })
                val tracks = downloads[id.asString()].orEmpty()
                id to when {
                    tracks.isEmpty() -> DownloadState.Failed
                    tracks.any { it.state == Download.STATE_FAILED } -> DownloadState.Failed
                    tracks.all { it.state == Download.STATE_COMPLETED } -> DownloadState.Completed
                    else -> {
                        val total = tracks.sumOf { it.contentLength.coerceAtLeast(0) }
                        val done = tracks.sumOf { it.bytesDownloaded }
                        DownloadState.Running(if (total > 0) done.toFloat() / total else 0f)
                    }
                }
            }
            loaded.complete(Unit)
        }
    }

    private fun trackDownloadId(id: MediaId.Playable, trackIndex: Int) = "${id.asString()}#$trackIndex"

    /**
     * The manager downloads on its own while the process lives, the service only keeps it alive with a notification.
     * Android refuses to start it from the background, e.g. from [AutoDownloadWorker], the download still runs then.
     */
    private fun startService() {
        try {
            DownloadService.start(context, ShelfDownloadService::class.java)
        } catch (e: IllegalStateException) {
            Log.i(TAG, "Download service not started from the background", e)
        }
    }

    private companion object {
        const val TAG = "Downloads"
    }


}

@OptIn(UnstableApi::class)
class ShelfDownloadService : DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.download_channel,
    0,
) {
    private val notifications by lazy { DownloadNotificationHelper(this, CHANNEL_ID) }

    override fun getDownloadManager(): DownloadManager = PlaybackGraph.get(this).downloadManager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: List<Download>, notMetRequirements: Int): Notification =
        notifications.buildProgressNotification(
            this,
            R.drawable.ic_notification,
            null,
            getString(R.string.download_progress),
            downloads,
            notMetRequirements,
        )

    private companion object {
        const val NOTIFICATION_ID = 2
        const val CHANNEL_ID = "downloads"
    }
}
