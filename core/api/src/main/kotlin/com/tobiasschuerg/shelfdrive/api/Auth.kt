package com.tobiasschuerg.shelfdrive.api

import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import java.io.IOException

/** Where the client keeps the server url and tokens. Implementations must be thread safe. */
interface AuthStore {
    val serverUrl: okhttp3.HttpUrl?
    val accessToken: String?
    val refreshToken: String?

    fun onTokensRefreshed(accessToken: String, refreshToken: String?)

    /** The refresh token was rejected, the user has to log in again. */
    fun onAuthLost()
}

internal class AuthInterceptor(private val auth: AuthStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val server = auth.serverUrl
        val token = auth.accessToken
        if (server == null || token == null || request.header(AUTHORIZATION) != null || request.url.host != server.host) {
            return chain.proceed(request)
        }
        return chain.proceed(request.newBuilder().header(AUTHORIZATION, "Bearer $token").build())
    }
}

/** Refreshes the short-lived access token (server 2.26+) when a request comes back with 401. */
internal class TokenAuthenticator(
    private val auth: AuthStore,
    private val client: OkHttpClient,
    private val json: Json,
) : Authenticator {

    private val lock = Any()

    override fun authenticate(route: Route?, response: Response): Request? {
        val sentToken = response.request.header(AUTHORIZATION)?.removePrefix("Bearer ") ?: return null
        if (response.priorResponse != null) return null // the refreshed token was rejected as well

        val token = synchronized(lock) {
            val current = auth.accessToken
            if (current != null && current != sentToken) current else refresh()
        } ?: return null
        return response.request.newBuilder().header(AUTHORIZATION, "Bearer $token").build()
    }

    private fun refresh(): String? {
        val server = auth.serverUrl ?: return null
        val refreshToken = auth.refreshToken ?: run {
            auth.onAuthLost()
            return null
        }
        val request = Request.Builder()
            .url(server.resolvePath("auth/refresh"))
            .header("x-refresh-token", refreshToken)
            .post(ByteArray(0).toRequestBody())
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> {
                        val user = json.decodeFromString<LoginResponse>(response.body.string()).user
                        val access = user.accessToken ?: user.token ?: return null
                        auth.onTokensRefreshed(access, user.refreshToken ?: refreshToken)
                        access
                    }

                    response.code == 401 || response.code == 403 -> {
                        auth.onAuthLost()
                        null
                    }

                    else -> null
                }
            }
        } catch (_: IOException) {
            null // offline, keep the tokens and try again later
        }
    }
}

private const val AUTHORIZATION = "Authorization"
