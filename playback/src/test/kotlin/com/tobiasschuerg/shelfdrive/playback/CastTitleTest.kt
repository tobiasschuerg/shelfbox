package com.tobiasschuerg.shelfdrive.playback

import androidx.media3.common.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CastTitleTest {

    private val book = MediaId.Book("item").asString()
    private val tracks = listOf(
        CastTrack(book, 0, startMs = 0, durationMs = 60_000),
        CastTrack(book, 1, startMs = 60_000, durationMs = 30_000),
        CastTrack(book, 2, startMs = 90_000, durationMs = 45_000),
    )
    private val title = CastTitle(MediaItem.Builder().setMediaId(book).build(), tracks)

    @Test
    fun `track ids survive the trip through the Cast device`() {
        tracks.forEach { assertEquals(it, CastTrack.parse(it.mediaId)) }
        val episode = CastTrack(MediaId.Episode("show", "ep").asString(), 0, 0, 1_234, load = 17)
        assertEquals(episode, CastTrack.parse(episode.mediaId))
    }

    @Test
    fun `loads of the same file are told apart`() {
        val first = tracks[1].copy(load = 1)
        val second = tracks[1].copy(load = 2)
        assertNotEquals(first.mediaId, second.mediaId)
        assertEquals(2, CastTrack.parse(second.mediaId)?.load)
    }

    @Test
    fun `other media ids are no tracks`() {
        assertNull(CastTrack.parse(null))
        assertNull(CastTrack.parse(book))
        assertNull(CastTrack.parse("https://example.com/a.mp3"))
    }

    @Test
    fun `book positions map to the file playing and the position in it`() {
        assertEquals(0 to 0L, title.locate(0))
        assertEquals(0 to 59_999L, title.locate(59_999))
        assertEquals(1 to 0L, title.locate(60_000))
        assertEquals(2 to 10_000L, title.locate(100_000))
    }

    @Test
    fun `positions outside the book stay at its ends`() {
        assertEquals(135_000L, title.durationMs)
        assertEquals(0 to 0L, title.locate(-5_000))
        assertEquals(2 to 45_000L, title.locate(200_000))
    }
}
