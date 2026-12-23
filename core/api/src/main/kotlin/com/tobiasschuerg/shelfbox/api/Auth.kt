package com.tobiasschuerg.shelfbox.api

import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import java.io.IOException

/** Where the client keeps the server url and tokens. Implementations must be thread safe. */
interface AuthStore {
    val serverUrl: HttpUrl?
    val accessToken: String?
    val refreshToken: String?

    /** Sent with every request to its host, for a server behind Cloudflare Access. */
    val serviceToken: ServiceToken? get() = null

    fun onTokensRefreshed(accessToken: String, refreshToken: String?)

    /** The refresh token was rejected, the user has to log in again. */
    fun onAuthLost()
}

/** Cloudflare Access service token for [host], lets the app through an Access gate that a browser would need a login for. */
data class ServiceToken(val host: String, val clientId: String, val clientSecret: String) {
    override fun toString() = "ServiceToken($host, $clientId)"
}

/** Cloudflare Access wants a login, the service token is missing or not allowed by the application's policies. */
class AccessBlockedException(host: String) : IOException("Blocked by Cloudflare Access on $host, check the service token")

/**
 * Adds the [ServiceToken] headers. A network interceptor, so it sees every hop and a redirect to another host never
 * gets them. Access answers a request it doesn't let through with a redirect to its login page, which is reported
 * as [AccessBlockedException] instead of a confusing html page or redirect loop.
 */
internal class ServiceTokenInterceptor(private val auth: AuthStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = auth.serviceToken?.takeIf { it.host == request.url.host }
        val response = chain.proceed(if (token == null) request else request.withServiceToken(token))
        val location = if (response.isRedirect) response.header("Location")?.let(request.url::resolve) else null
        if (location != null && location.host.endsWith(CLOUDFLARE_ACCESS_DOMAIN)) {
            response.close()
            throw AccessBlockedException(request.url.host)
        }
        return response
    }

    private fun Request.withServiceToken(token: ServiceToken): Request = try {
        newBuilder()
            .header(CF_ACCESS_CLIENT_ID, token.clientId)
            .header(CF_ACCESS_CLIENT_SECRET, token.clientSecret)
            .build()
    } catch (e: IllegalArgumentException) {
        // OkHttp lets anything but an IOException crash the app
        throw IOException("The service token contains characters that can't be sent", e)
    }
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
        } catch (_: IllegalArgumentException) {
            null // not the server's answer, e.g. a captive portal. Would crash the app on OkHttp's thread
        }
    }
}

private const val AUTHORIZATION = "Authorization"
private const val CF_ACCESS_CLIENT_ID = "CF-Access-Client-Id"
private const val CF_ACCESS_CLIENT_SECRET = "CF-Access-Client-Secret"
private const val CLOUDFLARE_ACCESS_DOMAIN = ".cloudflareaccess.com"
