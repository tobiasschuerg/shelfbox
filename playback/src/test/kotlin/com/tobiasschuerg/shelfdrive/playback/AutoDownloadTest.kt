package com.tobiasschuerg.shelfdrive.playback

import com.tobiasschuerg.shelfdrive.api.MediaProgress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDownloadTest {

    private val hour = 60 * 60 * 1000L
    private val now = 10 * hour

    @Test
    fun `keeps episodes that are not finished`() {
        assertFalse(AutoDownloadWorker.isPlayedLongEnough(null, now))
        assertFalse(AutoDownloadWorker.isPlayedLongEnough(progress(finished = false, finishedAt = null, lastUpdate = 0), now))
    }

    @Test
    fun `keeps episodes finished less than an hour ago`() {
        assertFalse(AutoDownloadWorker.isPlayedLongEnough(progress(finished = true, finishedAt = now - hour + 1, lastUpdate = 0), now))
    }

    @Test
    fun `removes episodes finished an hour ago`() {
        assertTrue(AutoDownloadWorker.isPlayedLongEnough(progress(finished = true, finishedAt = now - hour, lastUpdate = now), now))
    }

    @Test
    fun `falls back to the last update without a finish time`() {
        assertTrue(AutoDownloadWorker.isPlayedLongEnough(progress(finished = true, finishedAt = null, lastUpdate = now - 2 * hour), now))
        assertFalse(AutoDownloadWorker.isPlayedLongEnough(progress(finished = true, finishedAt = null, lastUpdate = now), now))
    }

    private fun progress(finished: Boolean, finishedAt: Long?, lastUpdate: Long) = MediaProgress(
        libraryItemId = "item",
        episodeId = "episode",
        isFinished = finished,
        finishedAt = finishedAt,
        lastUpdate = lastUpdate,
    )
}
