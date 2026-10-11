package com.tobiasschuerg.shelfdrive

import com.tobiasschuerg.shelfdrive.api.AbsApi
import com.tobiasschuerg.shelfdrive.api.AbsHttpException
import com.tobiasschuerg.shelfdrive.data.Account
import com.tobiasschuerg.shelfdrive.data.DataGraph
import okhttp3.HttpUrl
import java.io.IOException

sealed interface LoginResult {
    data object Success : LoginResult
    data object InvalidUrl : LoginResult
    data class Unreachable(val reason: String) : LoginResult
    data object WrongCredentials : LoginResult
}

class AccountActions(private val graph: DataGraph) {

    suspend fun login(serverInput: String, username: String, password: String): LoginResult {
        val server = findServer(serverInput) ?: return if (AbsApi.parseServerUrl(serverInput) == null) {
            LoginResult.InvalidUrl
        } else {
            LoginResult.Unreachable(lastError ?: "?")
        }
        return try {
            val response = graph.api.login(server, username.trim(), password)
            val user = response.user
            val accessToken = user.accessToken ?: user.token ?: return LoginResult.WrongCredentials
            graph.repository.clear()
            graph.accounts.login(
                Account(server, user.id, user.username, response.userDefaultLibraryId),
                accessToken,
                user.refreshToken,
            )
            LoginResult.Success
        } catch (e: AbsHttpException) {
            if (e.code == 401) LoginResult.WrongCredentials else LoginResult.Unreachable(e.message.orEmpty())
        } catch (e: IOException) {
            LoginResult.Unreachable(e.message ?: e.javaClass.simpleName)
        }
    }

    suspend fun logout() {
        runCatching { graph.api.logout() }
        graph.accounts.logout()
        graph.repository.clear()
    }

    private var lastError: String? = null

    /** Without a scheme, try https first and fall back to http, which many home servers use. */
    private suspend fun findServer(input: String): HttpUrl? {
        val parsed = AbsApi.parseServerUrl(input) ?: return null
        val candidates = if ("://" in input) listOf(parsed) else listOf(parsed.newBuilder().scheme("https").build(), parsed)
        for (candidate in candidates) {
            try {
                val status = graph.api.status(candidate)
                if (status.app == null || status.app == "audiobookshelf") return candidate
            } catch (e: IOException) {
                lastError = e.message ?: e.javaClass.simpleName
            } catch (e: kotlinx.serialization.SerializationException) {
                lastError = "Not an Audiobookshelf server"
            }
        }
        return null
    }
}
