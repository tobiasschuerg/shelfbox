package com.tobiasschuerg.shelfbox

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvLoginTest {

    private val login = NewLogin("https://abs.example.com/", "u", "dev", accessToken = "access1", refreshToken = "refresh1")
    private val received = mutableListOf<NewLogin>()

    /** Runs [block] with the code of a waiting TV. */
    private fun withTv(accepts: Boolean = true, block: suspend (TvCode) -> Unit) = runBlocking {
        withTimeout(20_000) {
            val code = CompletableDeferred<TvCode>()
            val tv = async(Dispatchers.Default) {
                receiveTvLogin(listOf("127.0.0.1"), "TV", code::complete) { received.add(it) && accepts }
            }
            block(code.await())
            tv.cancelAndJoin()
        }
    }

    @Test
    fun `the login arrives and the code is used up`() = withTv { code ->
        assertTrue(code.send(login))
        assertFalse(code.send(login))
        assertEquals(listOf(login), received)
    }

    @Test
    fun `keeps waiting after a login with the wrong key`() = withTv { code ->
        assertFalse(TvCode.create(code.addresses, code.port, "TV").send(login))
        assertTrue(received.isEmpty())
        assertTrue(code.send(login))
    }

    @Test
    fun `tells the phone when the login was not taken`() = withTv(accepts = false) { code ->
        assertFalse(code.send(login))
    }

    @Test
    fun `reads its own code`() {
        val code = TvCode.create(listOf("192.168.1.5", "10.0.0.2"), 4321, "Living | room")

        assertEquals(code, TvCode.decode(code.encode()))
        assertFalse(code.key in code.toString())
    }

    @Test
    fun `ignores other codes and addresses outside the home network`() {
        val code = TvCode.create(listOf("192.168.1.5"), 4321, "TV")

        assertNull(TvCode.decode("https://example.com"))
        listOf("8.8.8.8", "example.com", "192.168.1.5,8.8.8.8", "192.168.1.999", "").forEach { address ->
            assertNull(address, TvCode.decode(code.copy(addresses = listOf(address)).encode()))
        }
        assertNull(TvCode.decode(code.copy(port = 0).encode()))
        assertNull(TvCode.decode(code.copy(key = "short").encode()))
    }
}
