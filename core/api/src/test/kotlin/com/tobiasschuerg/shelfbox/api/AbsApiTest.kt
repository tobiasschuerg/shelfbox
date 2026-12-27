package com.tobiasschuerg.shelfbox.api

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class AbsApiTest {

    private val server = MockWebServer()
    private lateinit var auth: FakeAuth
    private lateinit var api: AbsApi

    @Before
    fun setUp() {
        server.start()
        auth = FakeAuth(server.url("/abs/"), access = "old", refresh = "r1")
        api = AbsApi(auth)
    }

    @After
    fun tearDown() = server.close()

    @Test
    fun `adds bearer token and keeps the sub path`() = runTest {
        server.enqueue(MockResponse(body = """{"libraries":[{"id":"b","name":"Books","mediaType":"book","displayOrder":2},{"id":"p","name":"Pods","mediaType":"podcast","displayOrder":1}]}"""))

        val libraries = api.libraries()

        assertEquals(listOf("p", "b"), libraries.map { it.id })
        assertTrue(libraries.first().isPodcast)
        val request = server.takeRequest()
        assertEquals("/abs/api/libraries", request.target)
        assertEquals("Bearer old", request.headers["Authorization"])
    }

    @Test
    fun `refreshes the access token on 401 and retries`() = runTest {
        server.enqueue(MockResponse(code = 401))
        server.enqueue(MockResponse(body = """{"user":{"id":"u","username":"dev","accessToken":"new","refreshToken":"r2"}}"""))
        server.enqueue(MockResponse(body = """{"libraryItems":[]}"""))

        api.itemsInProgress()

        assertEquals("Bearer old", server.takeRequest().headers["Authorization"])
        val refresh = server.takeRequest()
        assertEquals("/abs/auth/refresh", refresh.target)
        assertEquals("r1", refresh.headers["x-refresh-token"])
        assertEquals("Bearer new", server.takeRequest().headers["Authorization"])
        assertEquals("new", auth.accessToken)
        assertEquals("r2", auth.refreshToken)
        assertFalse(auth.lost)
    }

    @Test
    fun `rejected refresh token logs out`() = runTest {
        server.enqueue(MockResponse(code = 401))
        server.enqueue(MockResponse(code = 401))

        val error = runCatching { api.itemsInProgress() }.exceptionOrNull()

        assertEquals(401, (error as AbsHttpException).code)
        assertTrue(auth.lost)
    }

    @Test
    fun `parses series given as object or list`() {
        val single = api.json.decodeFromString<MediaMetadata>("""{"title":"A","series":{"id":"s","name":"S","sequence":"3"}}""")
        val list = api.json.decodeFromString<MediaMetadata>("""{"title":"A","series":[{"id":"s","sequence":"1"}]}""")
        val missing = api.json.decodeFromString<MediaMetadata>("""{"title":"A","series":null}""")

        assertEquals("3", single.series.single().sequence)
        assertEquals("1", list.series.single().sequence)
        assertTrue(missing.series.isEmpty())
    }

    @Test
    fun `parses play session`() {
        val session = api.json.decodeFromString<PlaybackSession>(
            """{"id":"s1","libraryItemId":"li","episodeId":null,"mediaType":"book","duration":905.6,"currentTime":12.5,
               "chapters":[{"id":0,"start":0,"end":100.5,"title":"One"}],
               "audioTracks":[{"index":1,"startOffset":0,"duration":905.6,"contentUrl":"/api/items/li/file/1","mimeType":"audio/mp4"}],
               "libraryItem":{"id":"li","media":{}}}""",
        )
        assertNull(session.episodeId)
        assertEquals(1, session.audioTracks.size)
        assertEquals("One", session.chapters.single().title)
    }

    @Test
    fun `parses server urls`() {
        assertEquals("http://192.168.1.2:13378/", AbsApi.parseServerUrl("192.168.1.2:13378").toString())
        assertEquals("https://abs.example.com/sub/", AbsApi.parseServerUrl(" https://abs.example.com/sub/ ").toString())
        assertNull(AbsApi.parseServerUrl(""))
        assertEquals("http://h/sub/api/items/x/file/1", AbsApi.parseServerUrl("h/sub")!!.resolvePath("/api/items/x/file/1").toString())
    }

    private class FakeAuth(override val serverUrl: HttpUrl?, access: String?, refresh: String?) : AuthStore {
        @Volatile override var accessToken: String? = access
        @Volatile override var refreshToken: String? = refresh
        @Volatile var lost = false
        @Volatile override var serviceToken: ServiceToken? = null

        override fun onTokensRefreshed(accessToken: String, refreshToken: String?) {
            this.accessToken = accessToken
            this.refreshToken = refreshToken
        }

        override fun onAuthLost() {
            lost = true
        }
    }

    @Test
    fun `openid start returns the provider url and the session cookies without following the redirect`() = runTest {
        server.enqueue(
            MockResponse(
                code = 302,
                headers = headersOf(
                    "Location", "https://idp.example.com/authorize?state=s1",
                    "Set-Cookie", "connect.sid=abc; Path=/; HttpOnly",
                    "Set-Cookie", "auth_method=openid-mobile; Max-Age=600; Path=/",
                ),
            ),
        )

        val start = api.startOpenId(server.url("/abs/"), "shelfbox://oauth", "s1", "challenge")

        assertEquals("https://idp.example.com/authorize?state=s1", start.authorizationUrl)
        assertEquals("connect.sid=abc; auth_method=openid-mobile", start.cookies)
        val request = server.takeRequest()
        assertEquals("/abs/auth/openid", request.url.encodedPath)
        assertEquals("shelfbox://oauth", request.url.queryParameter("redirect_uri"))
        assertEquals("code", request.url.queryParameter("response_type"))
        assertEquals("challenge", request.url.queryParameter("code_challenge"))
        assertEquals("S256", request.url.queryParameter("code_challenge_method"))
        assertEquals("s1", request.url.queryParameter("state"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `openid start reports a redirect uri the server does not allow`() = runTest {
        server.enqueue(MockResponse(code = 400, body = "Invalid redirect_uri"))

        val error = runCatching { api.startOpenId(server.url("/abs/"), "shelfbox://oauth", "s1", "c") }.exceptionOrNull()

        assertTrue(error is AbsHttpException && error.code == 400 && "redirect_uri" in error.message.orEmpty())
    }

    @Test
    fun `openid finish sends verifier and cookies and reads the login`() = runTest {
        server.enqueue(MockResponse(body = """{"user":{"id":"u1","username":"tobi","accessToken":"a","refreshToken":"r"},"userDefaultLibraryId":"lib"}"""))

        val login = api.finishOpenId(server.url("/abs/"), OpenIdStart("https://idp", "connect.sid=abc"), "code1", "s1", "verifier1")

        assertEquals("a", login.user.accessToken)
        assertEquals("r", login.user.refreshToken)
        val request = server.takeRequest()
        assertEquals("/abs/auth/openid/callback", request.url.encodedPath)
        assertEquals("code1", request.url.queryParameter("code"))
        assertEquals("s1", request.url.queryParameter("state"))
        assertEquals("verifier1", request.url.queryParameter("code_verifier"))
        assertEquals("connect.sid=abc", request.headers["Cookie"])
        assertEquals("true", request.headers["x-return-tokens"])
    }

    @Test
    fun `sends the service token to the server, also before login and for the refresh`() = runTest {
        auth.serviceToken = ServiceToken(server.hostName, "id1", "secret1")
        server.enqueue(MockResponse(body = """{"app":"audiobookshelf"}"""))
        server.enqueue(MockResponse(code = 401))
        server.enqueue(MockResponse(body = """{"user":{"id":"u","username":"dev","accessToken":"new","refreshToken":"r2"}}"""))
        server.enqueue(MockResponse(body = """{"libraryItems":[]}"""))

        api.status(server.url("/abs/"))
        api.itemsInProgress()

        repeat(4) {
            val request = server.takeRequest()
            assertEquals(request.target, "id1", request.headers["CF-Access-Client-Id"])
            assertEquals(request.target, "secret1", request.headers["CF-Access-Client-Secret"])
        }
    }

    @Test
    fun `keeps the service token from other hosts`() = runTest {
        auth.serviceToken = ServiceToken("abs.example.com", "id1", "secret1")
        server.enqueue(MockResponse(body = """{"libraries":[]}"""))

        api.libraries()

        assertNull(server.takeRequest().headers["CF-Access-Client-Id"])
    }

    @Test
    fun `reports a redirect to the Cloudflare Access login`() = runTest {
        server.enqueue(MockResponse(code = 302, headers = headersOf("Location", "https://team.cloudflareaccess.com/cdn-cgi/access/login/abs")))

        val error = runCatching { api.status(server.url("/abs/")) }.exceptionOrNull()

        assertTrue(error.toString(), error is AccessBlockedException)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a refresh answered by something else keeps the login`() = runTest {
        server.enqueue(MockResponse(code = 401))
        server.enqueue(MockResponse(body = "<html>Hotel Wi-Fi</html>"))

        val error = runCatching { api.libraries() }.exceptionOrNull()

        assertEquals(401, (error as AbsHttpException).code)
        assertEquals("old", auth.accessToken)
        assertFalse(auth.lost)
    }

    @Test
    fun `an answer that isn't from the server is an IOException`() = runTest {
        server.enqueue(MockResponse(body = "<html>Hotel Wi-Fi</html>"))

        assertTrue(runCatching { api.libraries() }.exceptionOrNull() is UnexpectedResponseException)
    }

    @Test
    fun `requests after a logout fail with an IOException`() = runTest {
        val loggedOut = AbsApi(FakeAuth(null, access = null, refresh = null))

        assertTrue(runCatching { loggedOut.closeSession("s", null) }.exceptionOrNull() is NotLoggedInException)
    }

    @Test
    fun `ending another session doesn't touch the own one`() = runTest {
        server.enqueue(MockResponse(body = "{}"))

        api.endSession(server.url("/abs/"), "watch")

        val request = server.takeRequest()
        assertEquals("/abs/logout", request.target)
        assertEquals("watch", request.headers["x-refresh-token"])
        assertNull(request.headers["Authorization"])
        assertEquals("r1", auth.refreshToken)
    }

    @Test
    fun `a service token that can't be sent is an IOException`() = runTest {
        auth.serviceToken = ServiceToken(server.hostName, "id\u2026", "secret")

        assertTrue(runCatching { api.libraries() }.exceptionOrNull() is IOException)
    }

    @Test
    fun `status follows a redirect to where the server really is`() = runTest {
        server.enqueue(MockResponse(code = 301, headers = headersOf("Location", "/moved/status")))
        server.enqueue(MockResponse(body = """{"app":"audiobookshelf"}"""))

        val found = api.status(server.url("/abs/"))

        assertEquals(server.url("/moved/"), found.url)
        assertEquals("audiobookshelf", found.status.app)
    }
}
