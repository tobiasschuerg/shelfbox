package com.tobiasschuerg.shelfdrive

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import com.tobiasschuerg.shelfdrive.data.DataGraph
import com.tobiasschuerg.shelfdrive.data.DataGraphOwner

class ShelfApp : Application(), DataGraphOwner, SingletonImageLoader.Factory {

    override val dataGraph: DataGraph by lazy { DataGraph(this) }

    override fun onCreate() {
        super.onCreate()
        // Progress that couldn't be sent last time
        if (dataGraph.accounts.account.value != null) dataGraph.scheduleProgressSync()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .crossfade(true)
        .build()
}
