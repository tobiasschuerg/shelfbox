package com.tobiasschuerg.shelfbox.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class TitleProgressTest {

    @Test
    fun `completed files count as well`() {
        assertEquals(75, titleProgress(listOf(50f, 0f), tracks = 6))
    }

    @Test
    fun `finishing a file doesn't move it back`() {
        assertEquals(49, titleProgress(listOf(98f, 0f), tracks = 2))
        assertEquals(50, titleProgress(listOf(0f), tracks = 2))
    }

    @Test
    fun `unknown progress counts as nothing`() {
        assertEquals(0, titleProgress(listOf(-1f), tracks = 1))
    }

    @Test
    fun `more files than known so far`() {
        assertEquals(25, titleProgress(listOf(50f, 0f), tracks = 0))
        assertEquals(0, titleProgress(emptyList(), tracks = 0))
    }
}
