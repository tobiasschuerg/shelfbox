package com.tobiasschuerg.shelfbox.playback

import android.app.Notification
import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import com.tobiasschuerg.shelfbox.api.PlaybackSession
import com.tobiasschuerg.shelfbox.data.DataGraph
import com.tobiasschuerg.shelfbox.data.db.DownloadEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

sealed interface DownloadState {
    data object None : DownloadState
    data class Running(val percent: Float) : DownloadState
    data object Completed : DownloadState
    data object Failed : DownloadState
}

data class DownloadedTitle(val session: PlaybackSession, val title: String, val author: String?)

/** What the notification needs to know about a title, [tracks] is the number of files it consists of. */
class DownloadInfo(val title: String, val tracks: Int)

/**
 * Progress of a whole title in percent. [unfinished] has the progress of its files that aren't completed yet. All
 * files count the same, their sizes aren't known before they start.
 */
internal fun titleProgress(unfinished: List<Float>, tracks: Int): Int {
    val total = maxOf(tracks, unfinished.size)
    if (total == 0) return 0
    val completed = total - unfinished.size
    return ((completed * 100 + unfinished.sumOf { it.coerceIn(0f, 100f).toDouble() }) / total).toInt()
}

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

    /** By the data of the download requests, for the notification. */
    @Volatile
    var infos: Map<String, DownloadInfo> = emptyMap()
        private set

    /** The watch app holds downloads back with this until Wi-Fi is on. */
    val networkReady = MutableStateFlow(true)

    private val loaded = CompletableDeferred<Unit>()

    /** Conflated and handled one after the other, so an older reading never replaces a newer one. */
    private val refreshRequests = Channel<Unit>(Channel.CONFLATED)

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
        scope.launch {
            while (true) {
                val downloading = try {
                    loadStates()
                } catch (e: IOException) {
                    Log.w(TAG, "Reading the downloads failed", e)
                    false
                }
                // The manager doesn't tell about progress, look again while something is downloading
                if (downloading) withTimeoutOrNull(PROGRESS_INTERVAL) { refreshRequests.receive() } else refreshRequests.receive()
            }
        }
        scope.launch {
            val wifiOnlySetting = data.settings.playback.map { it.downloadOnWifiOnly }.distinctUntilChanged()
            combine(wifiOnlySetting, networkReady, ::Pair).collect { (wifiOnly, ready) ->
                val requirements = Requirements(if (wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)
                withContext(Dispatchers.Main) {
                    manager.requirements = requirements
                    if (!ready) {
                        manager.pauseDownloads()
                        return@withContext
                    }
                    val waited = manager.downloadsPaused
                    // It starts out paused, and only the service would resume it, which can't start from the background
                    manager.resumeDownloads()
                    // The service stops itself while everything is paused
                    if (waited && _states.value.values.any { it is DownloadState.Running }) startService()
                }
            }
        }
    }

    fun state(id: MediaId.Playable): DownloadState = _states.value[id] ?: DownloadState.None

    /**
     * @param auto downloaded by [AutoDownloadWorker], which may remove it again. Does nothing for titles that are
     * already downloaded, while a manual download keeps an auto downloaded title for good. Failed ones are
     * tried again.
     */
    suspend fun download(id: MediaId.Playable, auto: Boolean = false) {
        val existing = dao.get(id.itemId, id.episodeId.orEmpty())
        if (existing != null) {
            if (existing.auto && !auto) dao.put(existing.copy(auto = false))
            awaitStates()
            if (state(id) == DownloadState.Failed) enqueue(id, data.api.json.decodeFromString(existing.sessionJson))
            refresh()
            return
        }
        var item = data.repository.item(id.itemId)
        val session = ListeningSessions.snapshot(item, id.episodeId)
            // The cached show doesn't know an episode that just came out
            ?: data.repository.item(id.itemId, maxAge = Duration.ZERO, wait = true).let { fresh ->
                item = fresh
                ListeningSessions.snapshot(fresh, id.episodeId)
            }
            ?: throw IOException("Nothing to download for $id")
        // Not half of it when the user leaves the screen meanwhile
        withContext(NonCancellable) {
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
            enqueue(id, session)
        }
        refresh()
        // Fetch the cover now, it is needed offline
        withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openFileDescriptor(CoverProvider.uri(context, id.itemId), "r")?.close() }
        }
    }

    private suspend fun enqueue(id: MediaId.Playable, session: PlaybackSession) {
        // The manager belongs to the main thread
        withContext(Dispatchers.Main) {
            session.audioTracks.forEach { track ->
                val request = DownloadRequest.Builder(trackDownloadId(id, track.index), data.api.contentUrl(track.contentUrl).toString().toUri())
                    .setMimeType(track.mimeType)
                    .setData(id.asString().toByteArray())
                    .build()
                manager.addDownload(request)
            }
            startService()
        }
    }

    /** Waits until everything is downloaded or has to wait, e.g. for Wi-Fi, at most [timeout]. */
    suspend fun awaitIdle(timeout: Duration) {
        withTimeoutOrNull(timeout) {
            withContext(Dispatchers.Main) {
                while (!manager.isInitialized || manager.downloadsPaused || !(manager.isIdle || manager.isWaitingForRequirements)) {
                    delay(PROGRESS_INTERVAL)
                }
            }
        }
    }

    suspend fun remove(id: MediaId.Playable) = withContext(NonCancellable) {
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

    private fun refresh() {
        refreshRequests.trySend(Unit)
    }

    /** @return whether something is downloading right now */
    private suspend fun loadStates(): Boolean {
        val downloads = buildMap<String, MutableList<Download>> {
            manager.downloadIndex.getDownloads().use { cursor ->
                while (cursor.moveToNext()) {
                    val download = cursor.download
                    getOrPut(String(download.request.data)) { mutableListOf() } += download
                }
            }
        }
        val entities = dao.all()
        infos = entities.associate { entity ->
            val key = MediaId.playable(entity.itemId, entity.episodeId.ifEmpty { null }).asString()
            key to DownloadInfo(entity.title, downloads[key].orEmpty().size)
        }
        _states.value = entities.associate { entity ->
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
        return downloads.values.any { tracks -> tracks.any { it.state == Download.STATE_DOWNLOADING } }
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
        val PROGRESS_INTERVAL = 2.seconds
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

    override fun getForegroundNotification(downloads: List<Download>, notMetRequirements: Int): Notification {
        val byTitle = downloads.filter { it.state != Download.STATE_REMOVING }.groupBy { String(it.request.data) }
        val current = byTitle.entries.firstOrNull { (_, tracks) -> tracks.any { it.state == Download.STATE_DOWNLOADING } }
            // Waiting for the network or removing
            ?: return notifications.buildProgressNotification(this, R.drawable.ic_notification, null, null, downloads, notMetRequirements)
        val info = PlaybackGraph.get(this).downloads.infos[current.key]
        val more = byTitle.size - 1
        val status = getString(R.string.download_progress)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(info?.title?.ifEmpty { null } ?: status)
            .setContentText(if (more > 0) resources.getQuantityString(R.plurals.download_progress_more, more, more) else status)
            .setProgress(100, titleProgress(current.value.map { it.percentDownloaded }, info?.tracks ?: 0), false)
            .setOngoing(true)
            .setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private companion object {
        const val NOTIFICATION_ID = 2
        const val CHANNEL_ID = "downloads"
    }
}
