package com.tobiasschuerg.shelfbox

import com.tobiasschuerg.shelfbox.api.LoginResponse
import com.tobiasschuerg.shelfbox.api.ServiceToken
import com.tobiasschuerg.shelfbox.data.Account
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** What a login results in. The phone also sends it to the watch or TV, see [AccountActions.loginDevice]. */
@Serializable
data class NewLogin(
    val serverUrl: String,
    val userId: String,
    val username: String,
    val defaultLibraryId: String? = null,
    val accessToken: String,
    val refreshToken: String? = null,
    val accessHost: String? = null,
    val accessClientId: String? = null,
    val accessClientSecret: String? = null,
) {
    val account: Account get() = Account(serverUrl.toHttpUrl(), userId, username, defaultLibraryId)

    val serviceToken: ServiceToken?
        get() = ServiceToken(accessHost ?: return null, accessClientId ?: return null, accessClientSecret ?: return null)

    /** The same login for a device that reaches the server at another address. The service token only belongs to the old one. */
    fun at(server: HttpUrl): NewLogin = copy(serverUrl = server.toString()).let {
        if (accessHost == server.host) it else it.copy(accessHost = null, accessClientId = null, accessClientSecret = null)
    }

    /** Without the tokens. */
    override fun toString() = "NewLogin($serverUrl, $username)"

    fun encode(): ByteArray = json.encodeToString(this).toByteArray()

    companion object {
        /** Where the watch listens for it, also in the manifest of :wear. */
        const val PATH = "/shelfbox/login"

        /** Announced by the watch app, in its res/values/wear.xml. */
        const val WATCH_CAPABILITY = "shelfbox_watch"

        /** Answer of the watch once it is logged in. */
        val ACCEPTED = byteArrayOf(1)

        // The other device may have another version of the app
        private val json = Json { ignoreUnknownKeys = true }

        /** Null when these aren't the bytes of a login. */
        fun decode(bytes: ByteArray): NewLogin? = try {
            json.decodeFromString<NewLogin>(String(bytes)).also { it.account }
        } catch (_: IllegalArgumentException) {
            null
        }

        fun of(server: HttpUrl, response: LoginResponse, serviceToken: ServiceToken?): NewLogin? {
            val user = response.user
            return NewLogin(
                serverUrl = server.toString(),
                userId = user.id,
                username = user.username,
                defaultLibraryId = response.userDefaultLibraryId,
                accessToken = user.accessToken ?: user.token ?: return null,
                refreshToken = user.refreshToken,
                accessHost = serviceToken?.host,
                accessClientId = serviceToken?.clientId,
                accessClientSecret = serviceToken?.clientSecret,
            )
        }
    }
}
