package com.tobiasschuerg.shelfdrive.playback

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.tobiasschuerg.shelfdrive.api.MediaProgress
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration

/**
 * Keeps the [EPISODES] newest unfinished podcast episodes downloaded, and removes auto downloaded episodes
 * [REMOVE_AFTER] after they were finished.
 */
class AutoDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val graph = PlaybackGraph.get(applicationContext)
        val data = graph.data
        if (data.accounts.account.value == null) return Result.success()
        val repo = data.repository
        repo.refreshProgress(maxAge = Duration.ZERO)

        val now = System.currentTimeMillis()
        graph.downloads.all().filter { it.auto }.forEach { download ->
            val id = MediaId.playable(download.itemId, download.episodeId.ifEmpty { null })
            if (isPlayedLongEnough(repo.progressOf(id.itemId, id.episodeId), now)) {
                Log.i(TAG, "Removing played episode ${download.title}")
                graph.downloads.remove(id)
            }
        }

        if (!data.settings.playback.value.autoDownloadEpisodes) return Result.success()
        val newest = try {
            repo.newEpisodes(hideFinished = true, limit = EPISODES)
        } catch (e: Exception) {
            Log.w(TAG, "Loading new episodes failed", e)
            return Result.retry()
        }
        newest.forEach { entry ->
            val id = MediaId.Episode(entry.itemId, entry.episode.id)
            runCatching { graph.downloads.download(id, auto = true) }
                .onFailure { Log.w(TAG, "Downloading ${entry.episode.title} failed", it) }
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "AutoDownload"
        const val EPISODES = 10
        val REMOVE_AFTER = 1.hours
        private val INTERVAL = 15.minutes

        internal fun isPlayedLongEnough(progress: MediaProgress?, now: Long): Boolean {
            if (progress?.isFinished != true) return false
            val finishedAt = progress.finishedAt ?: progress.lastUpdate
            return now - finishedAt >= REMOVE_AFTER.inWholeMilliseconds
        }

        /** Checks regularly for new and played episodes. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<AutoDownloadWorker>(INTERVAL.toJavaDuration())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("auto-download", ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<AutoDownloadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("auto-download-now", ExistingWorkPolicy.REPLACE, request)
        }

        /** Runs once an hour after an episode was played, so it is removed on time and the next one gets fetched. */
        fun scheduleAfterPlayed(context: Context) {
            val request = OneTimeWorkRequestBuilder<AutoDownloadWorker>()
                .setInitialDelay((REMOVE_AFTER + 1.minutes).toJavaDuration())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("auto-download-played", ExistingWorkPolicy.REPLACE, request)
        }
    }
}
