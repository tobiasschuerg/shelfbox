package com.tobiasschuerg.shelfdrive.api

import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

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
    fun tearDown() = server.shutdown()

    @Test
    fun `adds bearer token and keeps the sub path`() = runTest {
        server.enqueue(MockResponse().setBody("""{"libraries":[{"id":"b","name":"Books","mediaType":"book","displayOrder":2},{"id":"p","name":"Pods","mediaType":"podcast","displayOrder":1}]}"""))

        val libraries = api.libraries()

        assertEquals(listOf("p", "b"), libraries.map { it.id })
        assertTrue(libraries.first().isPodcast)
        val request = server.takeRequest()
        assertEquals("/abs/api/libraries", request.path)
        assertEquals("Bearer old", request.getHeader("Authorization"))
    }

    @Test
    fun `refreshes the access token on 401 and retries`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setBody("""{"user":{"id":"u","username":"dev","accessToken":"new","refreshToken":"r2"}}"""))
        server.enqueue(MockResponse().setBody("""{"libraryItems":[]}"""))

        api.itemsInProgress()

        assertEquals("Bearer old", server.takeRequest().getHeader("Authorization"))
        val refresh = server.takeRequest()
        assertEquals("/abs/auth/refresh", refresh.path)
        assertEquals("r1", refresh.getHeader("x-refresh-token"))
        assertEquals("Bearer new", server.takeRequest().getHeader("Authorization"))
        assertEquals("new", auth.accessToken)
        assertEquals("r2", auth.refreshToken)
        assertFalse(auth.lost)
    }

    @Test
    fun `rejected refresh token logs out`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(401))

        runCatching { api.itemsInProgress() }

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
            MockResponse().setResponseCode(302)
                .setHeader("Location", "https://idp.example.com/authorize?state=s1")
                .addHeader("Set-Cookie", "connect.sid=abc; Path=/; HttpOnly")
                .addHeader("Set-Cookie", "auth_method=openid-mobile; Max-Age=600; Path=/"),
        )

        val start = api.startOpenId(server.url("/abs/"), "shelfdrive://oauth", "s1", "challenge")

        assertEquals("https://idp.example.com/authorize?state=s1", start.authorizationUrl)
        assertEquals("connect.sid=abc; auth_method=openid-mobile", start.cookies)
        val request = server.takeRequest()
        assertEquals("/abs/auth/openid", request.requestUrl!!.encodedPath)
        assertEquals("shelfdrive://oauth", request.requestUrl!!.queryParameter("redirect_uri"))
        assertEquals("code", request.requestUrl!!.queryParameter("response_type"))
        assertEquals("challenge", request.requestUrl!!.queryParameter("code_challenge"))
        assertEquals("S256", request.requestUrl!!.queryParameter("code_challenge_method"))
        assertEquals("s1", request.requestUrl!!.queryParameter("state"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `openid start reports a redirect uri the server does not allow`() = runTest {
        server.enqueue(MockResponse().setResponseCode(400).setBody("Invalid redirect_uri"))

        val error = runCatching { api.startOpenId(server.url("/abs/"), "shelfdrive://oauth", "s1", "c") }.exceptionOrNull()

        assertTrue(error is AbsHttpException && error.code == 400 && "redirect_uri" in error.message.orEmpty())
    }

    @Test
    fun `openid finish sends verifier and cookies and reads the login`() = runTest {
        server.enqueue(MockResponse().setBody("""{"user":{"id":"u1","username":"tobi","accessToken":"a","refreshToken":"r"},"userDefaultLibraryId":"lib"}"""))

        val login = api.finishOpenId(server.url("/abs/"), OpenIdStart("https://idp", "connect.sid=abc"), "code1", "s1", "verifier1")

        assertEquals("a", login.user.accessToken)
        assertEquals("r", login.user.refreshToken)
        val request = server.takeRequest()
        assertEquals("/abs/auth/openid/callback", request.requestUrl!!.encodedPath)
        assertEquals("code1", request.requestUrl!!.queryParameter("code"))
        assertEquals("s1", request.requestUrl!!.queryParameter("state"))
        assertEquals("verifier1", request.requestUrl!!.queryParameter("code_verifier"))
        assertEquals("connect.sid=abc", request.getHeader("Cookie"))
        assertEquals("true", request.getHeader("x-return-tokens"))
    }

    @Test
    fun `sends the service token to the server, also before login and for the refresh`() = runTest {
        auth.serviceToken = ServiceToken(server.hostName, "id1", "secret1")
        server.enqueue(MockResponse().setBody("""{"app":"audiobookshelf"}"""))
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setBody("""{"user":{"id":"u","username":"dev","accessToken":"new","refreshToken":"r2"}}"""))
        server.enqueue(MockResponse().setBody("""{"libraryItems":[]}"""))

        api.status(server.url("/abs/"))
        api.itemsInProgress()

        repeat(4) {
            val request = server.takeRequest()
            assertEquals(request.path, "id1", request.getHeader("CF-Access-Client-Id"))
            assertEquals(request.path, "secret1", request.getHeader("CF-Access-Client-Secret"))
        }
    }

    @Test
    fun `keeps the service token from other hosts`() = runTest {
        auth.serviceToken = ServiceToken("abs.example.com", "id1", "secret1")
        server.enqueue(MockResponse().setBody("""{"libraries":[]}"""))

        api.libraries()

        assertNull(server.takeRequest().getHeader("CF-Access-Client-Id"))
    }

    @Test
    fun `reports a redirect to the Cloudflare Access login`() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://team.cloudflareaccess.com/cdn-cgi/access/login/abs"))

        val error = runCatching { api.status(server.url("/abs/")) }.exceptionOrNull()

        assertTrue(error.toString(), error is AccessBlockedException)
        assertEquals(1, server.requestCount)
    }
}
