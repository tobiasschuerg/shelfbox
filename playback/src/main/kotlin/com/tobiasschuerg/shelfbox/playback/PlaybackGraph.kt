package com.tobiasschuerg.shelfbox.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.DownloadManager
import com.tobiasschuerg.shelfbox.data.dataGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.util.concurrent.Executors

/** Singletons of the playback layer, shared by the media service, the download service and the phone UI. */
@OptIn(UnstableApi::class)
class PlaybackGraph private constructor(context: Context) {

    private val appContext = context.applicationContext

    val data = appContext.dataGraph

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val databaseProvider = StandaloneDatabaseProvider(appContext)

    /** Holds downloaded audio. Never evicts, titles are removed explicitly. */
    private val audioCache = SimpleCache(File(appContext.filesDir, "audio"), NoOpCacheEvictor(), databaseProvider)

    /** Space used by downloaded audio. */
    val downloadedBytes: Long get() = audioCache.cacheSpace

    private val httpDataSource = OkHttpDataSource.Factory(data.api.client)
        .setUserAgent("ShelfBox")

    /** Reads downloaded tracks from the cache and streams everything else, without filling the cache while streaming. */
    val dataSourceFactory: DataSource.Factory = CacheDataSource.Factory()
        .setCache(audioCache)
        .setUpstreamDataSourceFactory(DefaultDataSource.Factory(appContext, httpDataSource))
        .setCacheWriteDataSinkFactory(null)

    val downloadManager = DownloadManager(appContext, databaseProvider, audioCache, httpDataSource, Executors.newFixedThreadPool(2)).apply {
        maxParallelDownloads = 2
    }

    val downloads = Downloads(appContext, data, downloadManager, scope)

    val sessions = ListeningSessions(appContext, data, downloads, scope)

    val browseTree = BrowseTree(appContext, data, downloads)

    val lastPlayed = LastPlayed(appContext)

    val lastPlaylist = LastPlaylist(appContext)

    /** Forgets what was played last, the next user shouldn't continue there. */
    fun clearHistory() {
        lastPlayed.clear()
        lastPlaylist.save(null)
        browseTree.clearHistory()
    }

    companion object {
        @Volatile
        private var instance: PlaybackGraph? = null

        fun get(context: Context): PlaybackGraph = instance ?: synchronized(this) {
            instance ?: PlaybackGraph(context).also { instance = it }
        }
    }
}
