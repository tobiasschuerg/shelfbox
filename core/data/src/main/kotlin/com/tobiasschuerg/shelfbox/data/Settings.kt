package com.tobiasschuerg.shelfbox.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlaybackSettings(
    val skipBackSeconds: Int = 15,
    val skipForwardSeconds: Int = 30,
    val speed: Float = 1f,
    /** Rewind this much when resuming after a pause, scaled by how long the pause was. */
    val smartRewind: Boolean = true,
    val sleepTimerMinutes: Int = 30,
    /** Hide finished episodes in "New episodes" and in podcast episode lists. */
    val hideFinishedEpisodes: Boolean = true,
    /** Wi-Fi only downloads. */
    val downloadOnWifiOnly: Boolean = true,
    /** Keep the newest unfinished episodes downloaded, and remove them again an hour after they were played. */
    val autoDownloadEpisodes: Boolean = true,
    /** Space auto downloads may use. */
    val autoDownloadLimitMb: Int = 1000,
    /** Continue with the next unfinished episode when one ends. */
    val autoplayNextEpisode: Boolean = true,
)

/** [defaults] apply until the user changes something. */
class Settings(context: Context, private val defaults: PlaybackSettings = PlaybackSettings()) {

    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _playback = MutableStateFlow(read())

    val playback: StateFlow<PlaybackSettings> = _playback.asStateFlow()

    @Synchronized
    fun update(transform: (PlaybackSettings) -> PlaybackSettings) {
        val updated = transform(_playback.value)
        _playback.value = updated
        prefs.edit {
            putInt("skip_back", updated.skipBackSeconds)
            putInt("skip_forward", updated.skipForwardSeconds)
            putFloat("speed", updated.speed)
            putBoolean("smart_rewind", updated.smartRewind)
            putInt("sleep_minutes", updated.sleepTimerMinutes)
            putBoolean("hide_finished_episodes", updated.hideFinishedEpisodes)
            putBoolean("download_wifi_only", updated.downloadOnWifiOnly)
            putBoolean("auto_download_episodes", updated.autoDownloadEpisodes)
            putInt("auto_download_limit_mb", updated.autoDownloadLimitMb)
            putBoolean("autoplay_next_episode", updated.autoplayNextEpisode)
        }
    }

    private fun read(): PlaybackSettings {
        return PlaybackSettings(
            skipBackSeconds = prefs.getInt("skip_back", defaults.skipBackSeconds),
            skipForwardSeconds = prefs.getInt("skip_forward", defaults.skipForwardSeconds),
            speed = prefs.getFloat("speed", defaults.speed),
            smartRewind = prefs.getBoolean("smart_rewind", defaults.smartRewind),
            sleepTimerMinutes = prefs.getInt("sleep_minutes", defaults.sleepTimerMinutes),
            hideFinishedEpisodes = prefs.getBoolean("hide_finished_episodes", defaults.hideFinishedEpisodes),
            downloadOnWifiOnly = prefs.getBoolean("download_wifi_only", defaults.downloadOnWifiOnly),
            autoDownloadEpisodes = prefs.getBoolean("auto_download_episodes", defaults.autoDownloadEpisodes),
            autoDownloadLimitMb = prefs.getInt("auto_download_limit_mb", defaults.autoDownloadLimitMb),
            autoplayNextEpisode = prefs.getBoolean("autoplay_next_episode", defaults.autoplayNextEpisode),
        )
    }
}
