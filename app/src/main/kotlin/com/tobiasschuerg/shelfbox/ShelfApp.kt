package com.tobiasschuerg.shelfbox

import androidx.annotation.OptIn
import androidx.media3.cast.Cast
import androidx.media3.common.util.UnstableApi
import com.tobiasschuerg.shelfbox.playback.AutoDownloadWorker

class ShelfApp : BaseApp() {

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        // Before the playback service and the Cast button use it
        Cast.getSingletonInstance(this).initialize()
        super.onCreate()
    }

    override fun onAccountChanged(loggedIn: Boolean) {
        if (loggedIn) AutoDownloadWorker.schedule(this) else AutoDownloadWorker.cancel(this)
    }
}
