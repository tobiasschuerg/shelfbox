package com.tobiasschuerg.shelfbox.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class UniqueKeysTest {

    @Test
    fun `a folder listed twice gets two keys`() {
        assertEquals(listOf("show/a", "show/b", "show/a (2)"), uniqueKeys(listOf("show/a", "show/b", "show/a")))
    }
}
