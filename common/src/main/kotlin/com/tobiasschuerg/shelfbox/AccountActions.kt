package com.tobiasschuerg.shelfbox

import com.tobiasschuerg.shelfbox.api.AbsApi
import com.tobiasschuerg.shelfbox.api.AbsHttpException
import com.tobiasschuerg.shelfbox.api.AccessBlockedException
import com.tobiasschuerg.shelfbox.api.FoundServer
import com.tobiasschuerg.shelfbox.api.LoginResponse
import com.tobiasschuerg.shelfbox.api.OpenIdStart
import com.tobiasschuerg.shelfbox.api.ServiceToken
import com.tobiasschuerg.shelfbox.api.UnexpectedResponseException
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.data.DataGraph
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.time.Duration.Companion.seconds

sealed interface LoginResult {
    data object Success : LoginResult

    /** [connect] found the server at [server], it offers the login methods in [authMethods] (empty on old servers). */
    data class Connected(val server: String, val authMethods: List<String>) : LoginResult
    data object InvalidUrl : LoginResult
    data class Unreachable(val reason: String) : LoginResult
    data object WrongCredentials : LoginResult

    /** Cloudflare Access in front of the server didn't let the app through. */
    data object AccessBlocked : LoginResult

    /** The browser has to open [url] to continue, the server sends it back to [AccountActions.OPENID_REDIRECT_URI]. */
    data class OpenIdStarted(val url: String) : LoginResult

    /** There is no browser to open the sign-in page with. */
    data object NoBrowser : LoginResult
    data object OpenIdUnavailable : LoginResult

    /** The server's "Allowed Mobile Redirect URIs" don't include [AccountActions.OPENID_REDIRECT_URI]. */
    data object OpenIdRedirectNotAllowed : LoginResult

    /** The browser came back to a sign-in this app process didn't start, or one already finished. */
    data object OpenIdExpired : LoginResult

    /** The login worked, but the watch or TV didn't take it. */
    data object DeviceUnreachable : LoginResult
}

/** Hands a login to the watch or TV, false when it didn't arrive. */
typealias SendLogin = suspend (NewLogin) -> Boolean

class AccountActions(private val graph: DataGraph) {

    /**
     * Cloudflare Access service token for the server in [serverInput], sent from the first request on. Blank
     * values remove it.
     */
    private fun useServiceToken(serverInput: String, clientId: String, clientSecret: String) {
        val host = AbsApi.parseServerUrl(serverInput)?.host
        graph.accounts.setServiceToken(
            if (host == null || clientId.isBlank() || clientSecret.isBlank()) null else ServiceToken(host, clientId.trim(), clientSecret.trim()),
        )
    }

    /** First step of the login: finds the server, with the service token if one is given. */
    suspend fun connect(serverInput: String, clientId: String, clientSecret: String): LoginResult {
        useServiceToken(serverInput, clientId, clientSecret)
        val (server, status) = findServer(serverInput) ?: return serverNotFound(serverInput)
        return LoginResult.Connected(server.toString(), status.authMethods)
    }

    suspend fun login(serverInput: String, username: String, password: String): LoginResult {
        val (server, _) = findServer(serverInput) ?: return serverNotFound(serverInput)
        return authenticate { storeLogin(newLogin(server, graph.api.login(server, username.trim(), password))) }
    }

    /** The server this device uses, or the one at [address], with its login methods, to log in a watch or TV there. */
    suspend fun connectForDevice(address: String? = null): LoginResult {
        val url = address ?: graph.accounts.serverUrl?.toString() ?: return LoginResult.InvalidUrl
        val (server, status) = findServer(url) ?: return serverNotFound(url)
        return LoginResult.Connected(server.toString(), status.authMethods)
    }

    /**
     * Logs in once more and hands the result to [send], the login of this device stays as it is. The other
     * device needs a session of its own: the server may replace a refresh token when it is used, which would log out one of two
     * devices sharing it.
     */
    suspend fun loginDevice(serverUrl: String, username: String, password: String, send: SendLogin): LoginResult {
        val server = AbsApi.parseServerUrl(serverUrl) ?: return LoginResult.InvalidUrl
        return authenticate { sendLogin(newLogin(server, graph.api.login(server, username.trim(), password)), send) }
    }

    /**
     * First half of an OpenID login: asks the server where to sign in and remembers the PKCE secrets. With [send] it is
     * for another device, see [loginDevice].
     */
    suspend fun startOpenId(serverInput: String, send: SendLogin? = null): LoginResult {
        val (server, status) = findServer(serverInput) ?: return serverNotFound(serverInput)
        if ("openid" !in status.authMethods) return LoginResult.OpenIdUnavailable
        val verifier = randomToken(32)
        val state = randomToken(16)
        return try {
            val start = graph.api.startOpenId(server, OPENID_REDIRECT_URI, state, codeChallenge(verifier))
            pendingOpenId = PendingOpenId(server, state, verifier, start, send)
            LoginResult.OpenIdStarted(start.authorizationUrl)
        } catch (e: AbsHttpException) {
            if (e.code == 400 && "redirect_uri" in e.message.orEmpty()) {
                LoginResult.OpenIdRedirectNotAllowed
            } else {
                LoginResult.Unreachable(e.message.orEmpty())
            }
        } catch (_: AccessBlockedException) {
            LoginResult.AccessBlocked
        } catch (e: IOException) {
            LoginResult.Unreachable(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Second half of an OpenID login, called with the query of the [OPENID_REDIRECT_URI] the browser opened. */
    suspend fun finishOpenId(code: String?, state: String?): LoginResult {
        val pending = pendingOpenId?.takeIf { it.state == state }
        pendingOpenId = null
        val outcome = if (pending?.send != null) _deviceOutcome else _openIdOutcome
        outcome.value = null
        _openIdFinishing.value = true
        val result = try {
            when {
                pending == null -> LoginResult.OpenIdExpired
                code.isNullOrEmpty() -> LoginResult.WrongCredentials
                else -> authenticate {
                    val response = graph.api.finishOpenId(pending.server, pending.start, code, pending.state, pending.verifier)
                    val login = newLogin(pending.server, response)
                    if (pending.send != null) sendLogin(login, pending.send) else storeLogin(login)
                }
            }
        } finally {
            _openIdFinishing.value = false
        }
        outcome.value = result
        return result
    }

    suspend fun logout() {
        // Good to have, but logging out also has to work without the server
        withTimeoutOrNull(LOGOUT_TIMEOUT) { catching { graph.api.logout() } }
        // The settings screen and its scope go away as soon as the account is gone
        withContext(NonCancellable) {
            graph.accounts.logout()
            graph.repository.clear()
        }
    }

    private suspend fun authenticate(block: suspend () -> LoginResult): LoginResult = try {
        block()
    } catch (e: AbsHttpException) {
        if (e.code == 401) LoginResult.WrongCredentials else LoginResult.Unreachable(e.message.orEmpty())
    } catch (_: AccessBlockedException) {
        LoginResult.AccessBlocked
    } catch (e: IOException) {
        LoginResult.Unreachable(e.message ?: e.javaClass.simpleName)
    }

    /** Null when the server didn't send a token. */
    private fun newLogin(server: HttpUrl, response: LoginResponse): NewLogin? =
        NewLogin.of(server, response, graph.accounts.serviceToken?.takeIf { it.host == server.host })

    private suspend fun sendLogin(login: NewLogin?, send: SendLogin): LoginResult {
        login ?: return LoginResult.WrongCredentials
        if (catching { send(login) }.getOrDefault(false)) return LoginResult.Success
        // Nobody would use this session
        withTimeoutOrNull(LOGOUT_TIMEOUT) { catching { endSession(login.serverUrl, login.refreshToken) } }
        return LoginResult.DeviceUnreachable
    }

    private suspend fun endSession(server: String, refreshToken: String?) {
        // Old servers have one token per user that never ends
        if (refreshToken != null) graph.api.endSession(server.toHttpUrl(), refreshToken)
    }

    /** On the watch or TV: takes over a login from the phone, and ends the one it had before. */
    suspend fun acceptLogin(login: NewLogin) = withContext(NonCancellable) {
        val oldServer = graph.accounts.account.value?.serverUrl?.toString()
        val oldRefreshToken = graph.accounts.refreshToken
        graph.accounts.setServiceToken(login.serviceToken)
        storeLogin(login)
        if (oldServer != null) graph.scope.launch { catching { endSession(oldServer, oldRefreshToken) } }
    }

    private suspend fun storeLogin(login: NewLogin?): LoginResult {
        login ?: return LoginResult.WrongCredentials
        // After an expired login the same user keeps progress that wasn't sent yet
        val sameUser = graph.accounts.lastUserId == login.userId && graph.accounts.lastServerUrl == login.serverUrl
        if (!sameUser) graph.repository.clear()
        graph.accounts.login(login.account, login.accessToken, login.refreshToken)
        return LoginResult.Success
    }

    private var lastError: String? = null
    private var accessBlocked = false

    private fun serverNotFound(input: String): LoginResult = when {
        AbsApi.parseServerUrl(input) == null -> LoginResult.InvalidUrl
        accessBlocked -> LoginResult.AccessBlocked
        else -> LoginResult.Unreachable(lastError ?: "?")
    }

    /** Without a scheme, try https first and fall back to http, which many home servers use. */
    private suspend fun findServer(input: String): FoundServer? {
        val parsed = AbsApi.parseServerUrl(input) ?: return null
        val candidates = if ("://" in input) listOf(parsed) else listOf(parsed.newBuilder().scheme("https").build(), parsed)
        for (candidate in candidates) {
            try {
                val found = graph.api.status(candidate)
                if (found.status.app == null || found.status.app == "audiobookshelf") return found
            } catch (_: AccessBlockedException) {
                accessBlocked = true
            } catch (_: UnexpectedResponseException) {
                lastError = "Not an Audiobookshelf server"
            } catch (e: IOException) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
        return null
    }

    private class PendingOpenId(
        val server: HttpUrl,
        val state: String,
        val verifier: String,
        val start: OpenIdStart,
        val send: SendLogin?,
    )

    companion object {
        /** Has to be listed under "Allowed Mobile Redirect URIs" in the server's OpenID settings. */
        const val OPENID_REDIRECT_URI = "shelfbox://oauth"

        private val LOGOUT_TIMEOUT = 5.seconds

        /** Lives as long as the process, the browser sign-in in between only takes a minute. */
        private var pendingOpenId: PendingOpenId? = null

        private val _openIdFinishing = MutableStateFlow(false)
        val openIdFinishing: StateFlow<Boolean> = _openIdFinishing.asStateFlow()

        private val _openIdOutcome = MutableStateFlow<LoginResult?>(null)

        /** How the last OpenID sign-in ended, for the login screen to show an error. */
        val openIdOutcome: StateFlow<LoginResult?> = _openIdOutcome.asStateFlow()

        fun clearOpenIdOutcome() {
            _openIdOutcome.value = null
        }

        private val _deviceOutcome = MutableStateFlow<LoginResult?>(null)

        /** The same for a sign-in that was for the watch or TV. */
        val deviceOutcome: StateFlow<LoginResult?> = _deviceOutcome.asStateFlow()

        fun clearDeviceOutcome() {
            _deviceOutcome.value = null
        }

        private val random = SecureRandom()

        private fun randomToken(bytes: Int): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also(random::nextBytes))

        internal fun codeChallenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    }
}
