package com.tobiasschuerg.shelfdrive

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.cast.Cast
import androidx.media3.common.util.UnstableApi
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import com.tobiasschuerg.shelfdrive.data.DataGraph
import com.tobiasschuerg.shelfdrive.data.DataGraphOwner
import com.tobiasschuerg.shelfdrive.playback.AutoDownloadWorker
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ShelfApp : Application(), DataGraphOwner, SingletonImageLoader.Factory {

    override val dataGraph: DataGraph by lazy { DataGraph(this) }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        // Before the playback service and the Cast button use it
        Cast.getSingletonInstance(this).initialize()
        // Progress that couldn't be sent last time
        if (dataGraph.accounts.account.value != null) dataGraph.scheduleProgressSync()
        MainScope().launch {
            dataGraph.accounts.account.map { it != null }.distinctUntilChanged().collect { loggedIn ->
                if (loggedIn) AutoDownloadWorker.schedule(this@ShelfApp)
            }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .crossfade(true)
        .build()
}
