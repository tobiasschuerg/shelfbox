package com.tobiasschuerg.shelfbox.data

import com.tobiasschuerg.shelfbox.api.MediaProgress
import com.tobiasschuerg.shelfbox.data.db.PendingProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ProgressMergeTest {

    private val key = ProgressKey("book", null)

    private fun server(currentTime: Double, lastUpdate: Long) =
        listOf(MediaProgress(id = "p1", libraryItemId = "book", currentTime = currentTime, lastUpdate = lastUpdate))

    private fun pending(currentTime: Double, updatedAt: Long) =
        listOf(PendingProgress("book", "", currentTime, 100.0, isFinished = false, updatedAt = updatedAt))

    @Test
    fun `an outdated server answer doesn't undo progress made here since`() {
        val change = LocalChange(20, MediaProgress(libraryItemId = "book", currentTime = 50.0, lastUpdate = 20))

        val merged = mergeProgress(server(10.0, lastUpdate = 10), emptyList(), mapOf(key to change))

        assertEquals(50.0, merged.getValue(key).currentTime, 0.0)
        assertEquals("the server's entry can still be deleted", "p1", merged.getValue(key).id)
    }

    @Test
    fun `reset progress stays reset while the server answer is outdated`() {
        val merged = mergeProgress(server(10.0, lastUpdate = 10), emptyList(), mapOf(key to LocalChange(20, null)))

        assertFalse(key in merged)
    }

    @Test
    fun `queued progress wins only over older progress on the server`() {
        assertEquals(30.0, mergeProgress(server(10.0, 10), pending(30.0, 20), emptyMap()).getValue(key).currentTime, 0.0)
        assertEquals(60.0, mergeProgress(server(60.0, 30), pending(30.0, 20), emptyMap()).getValue(key).currentTime, 0.0)
    }
}
