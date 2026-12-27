package com.tobiasschuerg.shelfbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchStatusTest {

    @Test
    fun `arrives on the phone as it was sent`() {
        val status = WatchStatus("dev", "https://abs.example.com/sub/", "1.0.0", 5_000_000_000)

        assertEquals(status, WatchStatus.decode(status.encode()))
        assertEquals(WatchStatus(), WatchStatus.decode(WatchStatus().encode()))
    }

    @Test
    fun `understands other versions of the app`() {
        assertEquals(WatchStatus("dev"), WatchStatus.decode("""{"username":"dev","new":1}""".toByteArray()))
    }

    @Test
    fun `ignores other bytes`() {
        assertNull(WatchStatus.decode(ByteArray(0)))
        assertNull(WatchStatus.decode("hello".toByteArray()))
    }
}
