package com.tobiasschuerg.shelfbox.wear

import com.tobiasschuerg.shelfbox.BaseApp
import com.tobiasschuerg.shelfbox.data.PlaybackSettings

class WearApp : BaseApp() {

    // Checking for new episodes every few minutes would drain the battery. WifiForDownloads takes care of the network:
    // connected through the phone, Android may not see the difference between Wi-Fi and mobile data
    override val defaultSettings get() = PlaybackSettings(autoDownloadEpisodes = false, downloadOnWifiOnly = false)

    lateinit var wifi: WifiForDownloads
        private set

    override fun onCreate() {
        super.onCreate()
        wifi = WifiForDownloads(this)
    }
}
