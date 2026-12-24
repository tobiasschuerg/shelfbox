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

/** What the phone and the TV app do on start. */
abstract class BaseApp : Application(), DataGraphOwner, SingletonImageLoader.Factory {

    protected open val defaultSettings: PlaybackSettings get() = PlaybackSettings()

    override val dataGraph: DataGraph by lazy { DataGraph(this, defaultSettings) }

    override fun onCreate() {
        super.onCreate()
        MainScope().launch {
            var wasLoggedIn = false
            dataGraph.accounts.account.map { it != null }.distinctUntilChanged().collect { loggedIn ->
                // Progress that couldn't be sent last time
                if (loggedIn) dataGraph.scheduleProgressSync()
                onAccountChanged(loggedIn)
                if (!loggedIn && wasLoggedIn) PlaybackGraph.get(this@BaseApp).clearHistory()
                wasLoggedIn = loggedIn
            }
        }
    }

    /** Called on start and after every login and logout. */
    protected open fun onAccountChanged(loggedIn: Boolean) = Unit

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .crossfade(true)
        .build()
}
