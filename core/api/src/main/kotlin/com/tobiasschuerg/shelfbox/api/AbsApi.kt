package com.tobiasschuerg.shelfbox.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.Base64
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AbsHttpException(val code: Int, message: String) : IOException("HTTP $code: $message")

/** The answer isn't what the server would send, e.g. the login page of a hotel Wi-Fi or a proxy. */
class UnexpectedResponseException(cause: Throwable) : IOException("Not an Audiobookshelf response", cause)

/** Nobody is logged in, e.g. because of a logout while requests were still going out. */
class NotLoggedInException : IOException("Not logged in")

/** Thin client for the Audiobookshelf server REST API. */
class AbsApi(
    private val auth: AuthStore,
    baseClient: OkHttpClient = OkHttpClient(),
) {
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        encodeDefaults = true
    }

    /** Every client below sends the service token, also before login and for the token refresh. */
    private val anonymousClient = baseClient.newBuilder().addNetworkInterceptor(ServiceTokenInterceptor(auth)).build()

    /** The OpenID flow needs the redirect and the session cookie of the first response, not the page behind it. */
    private val noRedirectClient = anonymousClient.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /** Client that authorizes requests to the configured server, also used for streaming audio. */
    val client: OkHttpClient = anonymousClient.newBuilder()
        .addInterceptor(AuthInterceptor(auth))
        .authenticator(TokenAuthenticator(auth, anonymousClient, json))
        .build()

    private val serverUrl: HttpUrl
        get() = auth.serverUrl ?: throw NotLoggedInException()

    /**
     * Asks [server] who it is. A redirect, usually from http to https, changes the url to use from then on: a login
     * sent to the old one would be redirected without its body, and later requests without their token.
     */
    suspend fun status(server: HttpUrl): FoundServer =
        anonymousClient.fetch(Request.Builder().url(server.resolvePath("status")).build()) { response ->
            val answered = response.request.url
            val url = if (answered.pathSegments.last() == "status") answered.resolve("./") else null
            FoundServer(url ?: server, decode(response))
        }

    suspend fun login(server: HttpUrl, username: String, password: String): LoginResponse {
        val request = Request.Builder()
            .url(server.resolvePath("login"))
            .header("x-return-tokens", "true")
            .post(json.encodeToString(LoginRequest(username, password)).toRequestBody(JSON))
            .build()
        return anonymousClient.fetch(request) { decode(it) }
    }

    /**
     * Starts the server's OpenID mobile flow (PKCE). The server answers with a redirect to the identity provider,
     * which the user opens in a browser. The returned cookies tie the later [finishOpenId] call to this sign-in.
     */
    suspend fun startOpenId(server: HttpUrl, redirectUri: String, state: String, codeChallenge: String): OpenIdStart {
        val url = server.resolvePath("auth/openid").newBuilder()
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("code_challenge", codeChallenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", state)
            .build()
        return noRedirectClient.fetch(Request.Builder().url(url).build()) { response ->
            if (!response.isRedirect) response.requireSuccess()
            val location = response.header("Location") ?: throw AbsHttpException(response.code, "No redirect to the identity provider")
            val cookies = response.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
            OpenIdStart(response.request.url.resolve(location)?.toString() ?: location, cookies)
        }
    }

    /** Exchanges the code the identity provider sent back for a login, like [login] does for a password. */
    suspend fun finishOpenId(server: HttpUrl, start: OpenIdStart, code: String, state: String, codeVerifier: String): LoginResponse {
        val url = server.resolvePath("auth/openid/callback").newBuilder()
            .addQueryParameter("state", state)
            .addQueryParameter("code", code)
            .addQueryParameter("code_verifier", codeVerifier)
            .build()
        val request = Request.Builder().url(url)
            .header("x-return-tokens", "true")
            .apply { if (start.cookies.isNotEmpty()) header("Cookie", start.cookies) }
            .build()
        return noRedirectClient.fetch(request) { decode(it) }
    }

    suspend fun logout() {
        val refresh = auth.refreshToken
        val request = Request.Builder().url(serverUrl.resolvePath("logout"))
            .apply { if (refresh != null) header("x-refresh-token", refresh) }
            .post(ByteArray(0).toRequestBody())
            .build()
        client.fetch(request) { }
    }

    /** Ends the session of [refreshToken], which isn't the one this client is logged in with. */
    suspend fun endSession(server: HttpUrl, refreshToken: String) {
        val request = Request.Builder().url(server.resolvePath("logout"))
            .header("x-refresh-token", refreshToken)
            .post(ByteArray(0).toRequestBody())
            .build()
        anonymousClient.fetch(request) { it.requireSuccess() }
    }

    suspend fun me(): User = get("api/me")

    suspend fun libraries(): List<Library> = get<LibrariesResponse>("api/libraries").libraries.sortedBy { it.displayOrder }

    suspend fun itemsInProgress(limit: Int = 25): List<LibraryItem> =
        get<ItemsInProgressResponse>("api/me/items-in-progress", "limit" to limit).libraryItems

    suspend fun recentEpisodes(libraryId: String, limit: Int = 50): List<PodcastEpisode> =
        get<RecentEpisodesResponse>("api/libraries/$libraryId/recent-episodes", "limit" to limit, "page" to 0).episodes

    suspend fun libraryItems(
        libraryId: String,
        sort: String = "media.metadata.title",
        desc: Boolean = false,
        filter: String? = null,
        collapseSeries: Boolean = false,
        limit: Int = 0,
        page: Int = 0,
    ): Paged<LibraryItem> = get(
        "api/libraries/$libraryId/items",
        "minified" to 1,
        "sort" to sort,
        "desc" to if (desc) 1 else 0,
        "filter" to filter,
        "collapseseries" to if (collapseSeries) 1 else 0,
        "limit" to limit,
        "page" to page,
    )

    suspend fun series(libraryId: String): List<Series> =
        get<Paged<Series>>("api/libraries/$libraryId/series", "minified" to 1, "sort" to "name", "limit" to MAX_PAGE).results

    suspend fun authors(libraryId: String): List<Author> =
        get<AuthorsResponse>("api/libraries/$libraryId/authors").authors

    suspend fun collections(libraryId: String): List<Collection> =
        get<Paged<Collection>>("api/libraries/$libraryId/collections", "minified" to 1, "sort" to "name", "limit" to MAX_PAGE).results

    suspend fun item(itemId: String): LibraryItem =
        get("api/items/$itemId", "expanded" to 1, "include" to "progress")

    suspend fun search(libraryId: String, query: String, limit: Int = 12): SearchResponse =
        get("api/libraries/$libraryId/search", "q" to query, "limit" to limit)

    suspend fun play(itemId: String, episodeId: String?, request: PlayRequest): PlaybackSession {
        val path = if (episodeId == null) "api/items/$itemId/play" else "api/items/$itemId/play/$episodeId"
        return post(path, json.encodeToString(request))
    }

    suspend fun syncSession(sessionId: String, sync: SyncRequest) {
        postUnit("api/session/$sessionId/sync", json.encodeToString(sync))
    }

    suspend fun closeSession(sessionId: String, sync: SyncRequest?) {
        postUnit("api/session/$sessionId/close", sync?.let { json.encodeToString(it) } ?: "{}")
    }

    suspend fun updateProgress(itemId: String, episodeId: String?, update: ProgressUpdate) {
        val path = if (episodeId == null) "api/me/progress/$itemId" else "api/me/progress/$itemId/$episodeId"
        val request = Request.Builder().url(serverUrl.resolvePath(path))
            .patch(json.encodeToString(update).toRequestBody(JSON))
            .build()
        client.fetch(request) { it.requireSuccess() }
    }

    suspend fun setFinished(itemId: String, episodeId: String?, finished: Boolean) {
        val path = if (episodeId == null) "api/me/progress/$itemId" else "api/me/progress/$itemId/$episodeId"
        val request = Request.Builder().url(serverUrl.resolvePath(path))
            .patch("""{"isFinished":$finished}""".toRequestBody(JSON))
            .build()
        client.fetch(request) { it.requireSuccess() }
    }

    /** Deletes a progress entry by its [MediaProgress.id], the title is unplayed again. */
    suspend fun deleteProgress(progressId: String) {
        val request = Request.Builder().url(serverUrl.resolvePath("api/me/progress/$progressId")).delete().build()
        client.fetch(request) { it.requireSuccess() }
    }

    suspend fun addBookmark(itemId: String, time: Double, title: String): Bookmark =
        post("api/me/item/$itemId/bookmark", json.encodeToString(BookmarkRequest(time, title)))

    suspend fun deleteBookmark(itemId: String, time: Double) {
        val request = Request.Builder().url(serverUrl.resolvePath("api/me/item/$itemId/bookmark/${formatSeconds(time)}")).delete().build()
        client.fetch(request) { it.requireSuccess() }
    }

    fun coverUrl(itemId: String, width: Int? = 400): HttpUrl = serverUrl.resolvePath("api/items/$itemId/cover").newBuilder()
        .apply { if (width != null) addQueryParameter("width", width.toString()) }
        .addQueryParameter("format", "jpeg")
        .build()

    /**
     * [url] with the access token as query parameter, for players that can't send the authorization header, like
     * a Cast device. The token expires like any other, so such urls only work for a while.
     */
    fun withToken(url: HttpUrl): HttpUrl {
        val token = auth.accessToken ?: return url
        return url.newBuilder().setQueryParameter("token", token).build()
    }

    /** Resolves a track's server-relative `contentUrl`. */
    fun contentUrl(contentUrl: String): HttpUrl = serverUrl.resolvePath(contentUrl)

    private suspend inline fun <reified T> get(path: String, vararg query: Pair<String, Any?>): T {
        val url = serverUrl.resolvePath(path).newBuilder().apply {
            query.forEach { (key, value) -> if (value != null) addQueryParameter(key, value.toString()) }
        }.build()
        return client.fetch(Request.Builder().url(url).build()) { decode(it) }
    }

    private suspend inline fun <reified T> post(path: String, body: String): T {
        val request = Request.Builder().url(serverUrl.resolvePath(path)).post(body.toRequestBody(JSON)).build()
        return client.fetch(request) { decode(it) }
    }

    private suspend fun postUnit(path: String, body: String) {
        val request = Request.Builder().url(serverUrl.resolvePath(path)).post(body.toRequestBody(JSON)).build()
        client.fetch(request) { it.requireSuccess() }
    }

    private inline fun <reified T> decode(response: Response): T {
        response.requireSuccess()
        val text = response.body.string()
        return try {
            json.decodeFromString<T>(text)
        } catch (e: IllegalArgumentException) { // includes SerializationException
            throw UnexpectedResponseException(e)
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** The series endpoint returns nothing for limit=0, so ask for "everything" explicitly. */
        private const val MAX_PAGE = 10_000

        /** Accepts input like `abs.example.com`, `192.168.1.2:13378` or `https://host/sub/path/`. */
        fun parseServerUrl(input: String): HttpUrl? {
            val trimmed = input.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
            return "$withScheme/".toHttpUrlOrNull()
        }

        /** Whole seconds without a trailing ".0", the server matches bookmarks by this value. */
        internal fun formatSeconds(time: Double): String = if (time % 1.0 == 0.0) time.toLong().toString() else time.toString()

        fun seriesFilter(seriesId: String) = "series.${base64(seriesId)}"

        fun authorFilter(authorId: String) = "authors.${base64(authorId)}"

        private fun base64(value: String) = Base64.getEncoder().encodeToString(value.toByteArray())
    }
}

/** Appends [path] to this base url, keeping a sub path the server may be hosted under. */
internal fun HttpUrl.resolvePath(path: String): HttpUrl {
    val base = if (encodedPath.endsWith("/")) this else newBuilder().addPathSegment("").build()
    // OkHttp replaces the trailing empty segment of the base with the first appended segment
    return base.newBuilder().query(null).addEncodedPathSegments(path.trimStart('/')).build()
}

internal fun Response.requireSuccess() {
    if (!isSuccessful) {
        val text = runCatching { body.string() }.getOrDefault("").take(200)
        throw AbsHttpException(code, text.ifBlank { message })
    }
}

/** Runs the call and reads the response off the main thread. */
internal suspend fun <T> OkHttpClient.fetch(request: Request, read: (Response) -> T): T = withContext(Dispatchers.IO) {
    newCall(request).await().use(read)
}

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, value, _ -> value.close() }
        }
    })
}
