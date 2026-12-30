package com.tobiasschuerg.shelfbox

import com.tobiasschuerg.shelfbox.api.LoginResponse
import com.tobiasschuerg.shelfbox.api.ServiceToken
import com.tobiasschuerg.shelfbox.api.User
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class NewLoginTest {

    private val server = "https://abs.example.com/sub/".toHttpUrl()
    private val response = LoginResponse(User("u", "dev", accessToken = "access1", refreshToken = "refresh1"), "lib")

    @Test
    fun `arrives on the watch as it was sent`() {
        val login = NewLogin.of(server, response, ServiceToken("abs.example.com", "client", "secret1"))!!

        val received = NewLogin.decode(login.encode())!!

        assertEquals(login, received)
        assertEquals(server, received.account.serverUrl)
        assertEquals("lib", received.account.defaultLibraryId)
        assertEquals(ServiceToken("abs.example.com", "client", "secret1"), received.serviceToken)
    }

    @Test
    fun `works without a service token`() {
        assertNull(NewLogin.decode(NewLogin.of(server, response, null)!!.encode())!!.serviceToken)
    }

    @Test
    fun `keeps the service token only on its host`() {
        val login = NewLogin.of(server, response, ServiceToken("abs.example.com", "client", "secret1"))!!

        val local = login.at("http://192.168.1.10:13378/".toHttpUrl())
        assertEquals("http://192.168.1.10:13378/", local.serverUrl)
        assertEquals("access1", local.accessToken)
        assertNull(local.serviceToken)
        assertEquals(login, login.at(server))
    }

    @Test
    fun `falls back to the only token of old servers`() {
        val login = NewLogin.of(server, LoginResponse(User("u", "dev", token = "legacy")), null)!!

        assertEquals("legacy", login.accessToken)
        assertNull(login.refreshToken)
        assertNull(NewLogin.of(server, LoginResponse(User("u", "dev")), null))
    }

    @Test
    fun `keeps secrets out of logs`() {
        val text = NewLogin.of(server, response, ServiceToken("abs.example.com", "client", "secret1")).toString()

        listOf("access1", "refresh1", "secret1").forEach { assertFalse(it in text) }
    }

    @Test
    fun `ignores other bytes`() {
        assertNull(NewLogin.decode("hello".toByteArray()))
        assertNull(NewLogin.decode("""{"serverUrl":"nonsense","userId":"u","username":"d","accessToken":"a"}""".toByteArray()))
    }
}
