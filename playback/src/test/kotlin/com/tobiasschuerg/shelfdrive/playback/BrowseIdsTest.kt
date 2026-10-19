package com.tobiasschuerg.shelfdrive.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseIdsTest {

    @Test
    fun `media ids survive a round trip`() {
        val ids = listOf(
            MediaId.Root, MediaId.ContinueListening, MediaId.NewEpisodes, MediaId.Libraries, MediaId.Downloads,
            MediaId.Library("l"), MediaId.LibraryShows("l"), MediaId.LibrarySeries("l"), MediaId.LibraryAuthors("l"),
            MediaId.LibraryCollections("l"), MediaId.LibraryTitles("l"), MediaId.LibraryRecentlyAdded("l"),
            MediaId.Series("l", "s"), MediaId.Author("l", "a"), MediaId.Collection("l", "c"), MediaId.Show("i"),
            MediaId.Book("i"), MediaId.Episode("i", "e"), MediaId.Group(MediaId.LibraryTitles("l"), 'A', 'F'),
            MediaId.Group(MediaId.LibraryAuthors("l"), '#', 'C'),
        )
        ids.forEach { assertEquals(it, MediaId.parse(it.asString())) }
    }

    @Test
    fun `listed ids keep the playable and the list`() {
        val episode = MediaId.Episode("i", "e")
        val inShow = episode.listedIn(MediaId.Show("s"))
        assertEquals(episode, MediaId.parse(inShow))
        assertEquals(MediaId.Show("s"), MediaId.parseList(inShow))
        assertEquals(MediaId.NewEpisodes, MediaId.parseList(episode.listedIn(MediaId.NewEpisodes)))
        assertNull(MediaId.parseList(episode.asString()))
        assertNull(MediaId.parse("lib/x|new"))
    }

    @Test
    fun `unknown ids are rejected`() {
        assertNull(MediaId.parse("nope"))
        assertNull(MediaId.parse("lib/x/nope"))
        assertNull(MediaId.parse("lib/x/titles@AF"))
    }

    @Test
    fun `initials ignore accents and case`() {
        assertEquals('A', LetterGroups.initial("Ärger"))
        assertEquals('Z', LetterGroups.initial("zebra"))
        assertEquals('#', LetterGroups.initial("42"))
        assertEquals('#', LetterGroups.initial(null))
        assertTrue(LetterGroups.inRange("Conni", 'A', 'F'))
        assertFalse(LetterGroups.inRange("Känguru", 'A', 'F'))
    }

    @Test
    fun `ranges pack consecutive letters`() {
        val titles = listOf("1", "Apple", "Avocado", "Banana", "Cherry", "Cranberry", "Date", "Zucchini")
        assertEquals(listOf('#' to 'B', 'C' to 'Z'), LetterGroups.ranges(titles, maxPerGroup = 4))
        assertEquals(listOf('#' to 'Z'), LetterGroups.ranges(titles, maxPerGroup = 100))
    }
}
