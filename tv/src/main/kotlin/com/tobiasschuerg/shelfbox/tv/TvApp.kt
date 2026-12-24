package com.tobiasschuerg.shelfbox.tv

import com.tobiasschuerg.shelfbox.BaseApp
import com.tobiasschuerg.shelfbox.data.PlaybackSettings

class TvApp : BaseApp() {

    // A TV is always online and short on storage, so it only streams
    override val defaultSettings get() = PlaybackSettings(autoDownloadEpisodes = false)
}
