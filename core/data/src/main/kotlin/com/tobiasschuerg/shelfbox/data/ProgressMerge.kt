package com.tobiasschuerg.shelfbox.data

import com.tobiasschuerg.shelfbox.api.MediaProgress
import com.tobiasschuerg.shelfbox.data.db.PendingProgress

/** Progress changed on this device [at] some time, [progress] is null when it was reset. */
internal class LocalChange(val at: Long, val progress: MediaProgress?)

/**
 * What is known about the progress of every title: the [server]'s answer, corrected by progress that didn't reach
 * it yet, and by [changes] made here since it was asked.
 */
internal fun mergeProgress(
    server: List<MediaProgress>,
    pending: List<PendingProgress>,
    changes: Map<ProgressKey, LocalChange>,
): Map<ProgressKey, MediaProgress> = buildMap {
    server.forEach { put(ProgressKey(it.libraryItemId, it.episodeId), it) }
    pending.forEach { local ->
        val key = ProgressKey(local.itemId, local.episodeId.ifEmpty { null })
        val remote = get(key)
        if (remote == null || remote.lastUpdate < local.updatedAt) put(key, local.toMediaProgress(remote?.id))
    }
    changes.forEach { (key, change) ->
        val progress = change.progress
        if (progress == null) remove(key) else put(key, progress.copy(id = progress.id ?: get(key)?.id))
    }
}

private fun PendingProgress.toMediaProgress(serverId: String?) = MediaProgress(
    id = serverId,
    libraryItemId = itemId,
    episodeId = episodeId.ifEmpty { null },
    duration = duration,
    progress = if (duration > 0) currentTime / duration else 0.0,
    currentTime = currentTime,
    isFinished = isFinished,
    lastUpdate = updatedAt,
    finishedAt = if (isFinished) updatedAt else null,
)
