package com.tobiasschuerg.shelfdrive.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistTest {

    private val a = MediaId.Episode("show", "a")
    private val b = MediaId.Episode("show", "b")
    private val c = MediaId.Episode("show", "c")
    private val d = MediaId.Episode("show", "d")
    private val playlist = Playlist(MediaId.ContinueListening, listOf(a, b, c, d))

    @Test
    fun `next skips finished episodes`() {
        val finished = setOf(b, c)
        assertEquals(d, playlist.next(a) { it in finished })
        assertEquals(b, playlist.next(a) { false })
    }

    @Test
    fun `previous skips the episodes just finished`() {
        val finished = setOf(b, c)
        assertEquals(a, playlist.previous(d) { it in finished })
        assertEquals(c, playlist.previous(d) { false })
    }

    @Test
    fun `the ends of the list stop`() {
        assertNull(playlist.next(d) { false })
        assertNull(playlist.previous(a) { false })
        assertNull(playlist.next(c) { it == d })
    }

    @Test
    fun `episodes outside the list have no neighbours`() {
        val other = MediaId.Episode("other", "x")
        assertNull(playlist.next(other) { false })
        assertNull(playlist.previous(other) { false })
    }
}
