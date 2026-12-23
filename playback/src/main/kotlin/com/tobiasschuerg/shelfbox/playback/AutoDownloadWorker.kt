package com.tobiasschuerg.shelfbox.playback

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
import com.tobiasschuerg.shelfbox.api.MediaProgress
import com.tobiasschuerg.shelfbox.api.PodcastEpisode
import com.tobiasschuerg.shelfbox.api.catching
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration

/**
 * Keeps the [EPISODES] newest unfinished podcast episodes downloaded, as many as fit the size limit, and removes
 * auto downloaded episodes [REMOVE_AFTER] after they were finished.
 */
class AutoDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val graph = PlaybackGraph.get(applicationContext)
        val data = graph.data
        if (data.accounts.account.value == null) return Result.success()
        val repo = data.repository
        repo.refreshProgress(maxAge = Duration.ZERO, wait = true)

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
            repo.newEpisodes(hideFinished = true, limit = EPISODES, wait = true)
        } catch (e: IOException) {
            Log.w(TAG, "Loading new episodes failed", e)
            return Result.retry()
        }
        val limitBytes = data.settings.playback.value.autoDownloadLimitMb * 1_000_000L
        val keep = withinLimit(newest.map { MediaId.Episode(it.itemId, it.episode.id) to estimatedBytes(it.episode) }, limitBytes)

        // Make room: auto downloads that dropped out and weren't started yet
        graph.downloads.all().filter { it.auto }.forEach { download ->
            val id = MediaId.playable(download.itemId, download.episodeId.ifEmpty { null })
            val started = (repo.progressOf(id.itemId, id.episodeId)?.currentTime ?: 0.0) > 0
            if (id !in keep && !started) graph.downloads.remove(id)
        }
        keep.forEach { id ->
            catching { graph.downloads.download(id, auto = true) }
                .onFailure { Log.w(TAG, "Downloading $id failed", it) }
        }
        // The download service can't start from the background, so this keeps the process alive for the downloads
        graph.downloads.awaitIdle(DOWNLOAD_TIME)
        return Result.success()
    }

    companion object {
        private const val TAG = "AutoDownload"
        private const val PERIODIC_WORK = "auto-download"
        const val EPISODES = 10
        val REMOVE_AFTER = 1.hours
        private val INTERVAL = 15.minutes

        /** Workers are stopped after ten minutes, what is left continues with the next run. */
        private val DOWNLOAD_TIME = 8.minutes

        /** The leading entries whose sizes add up to at most [limitBytes]. */
        internal fun <T> withinLimit(sized: List<Pair<T, Long>>, limitBytes: Long): List<T> {
            var total = 0L
            return sized.takeWhile { (_, bytes) ->
                total += bytes
                total <= limitBytes
            }.map { it.first }
        }

        /** The file size, or a guess from the duration at 128 kbit/s when the server doesn't know it. */
        private fun estimatedBytes(episode: PodcastEpisode): Long =
            episode.size?.takeIf { it > 0 } ?: (episode.duration * 16_000).toLong()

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
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Nothing to check without an account. */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK)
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
