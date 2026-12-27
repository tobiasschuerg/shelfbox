package com.tobiasschuerg.shelfbox

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import com.tobiasschuerg.shelfbox.data.DataGraph
import com.tobiasschuerg.shelfbox.data.DataGraphOwner
import com.tobiasschuerg.shelfbox.data.PlaybackSettings
import com.tobiasschuerg.shelfbox.playback.PlaybackGraph
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What the phone, TV and watch app do on start. */
abstract class BaseApp : Application(), DataGraphOwner, SingletonImageLoader.Factory {

    protected open val defaultSettings: PlaybackSettings get() = PlaybackSettings()

    override val dataGraph: DataGraph by lazy { DataGraph(this, defaultSettings) }

    override fun onCreate() {
        super.onCreate()
        MainScope().launch {
            var lastUserId: String? = null
            dataGraph.accounts.account.map { it?.userId }.distinctUntilChanged().collect { userId ->
                val loggedIn = userId != null
                // Progress that couldn't be sent last time
                if (loggedIn) dataGraph.scheduleProgressSync()
                onAccountChanged(loggedIn)
                if (lastUserId != null) PlaybackGraph.get(this@BaseApp).clearHistory()
                lastUserId = userId
            }
        }
    }

    /** Called on start and after every login and logout. */
    protected open fun onAccountChanged(loggedIn: Boolean) = Unit

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .crossfade(true)
        .build()
}
