package com.tobiasschuerg.shelfbox.tv

import com.tobiasschuerg.shelfbox.playback.MediaId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaListTest {

    @Test
    fun `books and shows are shown as covers`() {
        assertTrue(showsCovers(MediaId.ContinueListening, listOf(true, true)))
        assertTrue(showsCovers(MediaId.LibraryTitles("a"), listOf(true, true, false)))
    }

    @Test
    fun `episodes and folders are shown as rows`() {
        assertFalse(showsCovers(MediaId.NewEpisodes, listOf(true, true)))
        assertFalse(showsCovers(MediaId.Show("a"), listOf(true, true)))
        // The "last opened" shortcut in front of the folders of a library
        assertFalse(showsCovers(MediaId.Library("a"), listOf(true, false, false, false, false, false)))
    }

    @Test
    fun `focus follows its title`() {
        assertEquals(2, focusTarget(listOf("new", "a", "b"), focusedKey = "b", focusedIndex = 1))
    }

    @Test
    fun `focus stays in place when its title is gone`() {
        assertEquals(1, focusTarget(listOf("a", "c"), focusedKey = "b", focusedIndex = 1))
        assertEquals(1, focusTarget(listOf("a", "b"), focusedKey = "c", focusedIndex = 2))
        assertEquals(0, focusTarget(emptyList(), focusedKey = "a", focusedIndex = 3))
    }
}
