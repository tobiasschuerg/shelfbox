package com.tobiasschuerg.shelfbox.data

import android.content.Context
import androidx.core.content.edit
import com.tobiasschuerg.shelfbox.api.AuthStore
import com.tobiasschuerg.shelfbox.api.ServiceToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

data class Account(
    val serverUrl: HttpUrl,
    val userId: String,
    val username: String,
    val defaultLibraryId: String?,
)

/**
 * Server url and tokens. Kept in plain shared preferences because OkHttp reads them synchronously
 * on its own threads.
 */
class AccountStore(context: Context) : AuthStore {

    private val prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val _account = MutableStateFlow(readAccount())

    val account: StateFlow<Account?> = _account.asStateFlow()

    /** Stable per install, the server groups listening sessions by it. */
    val deviceId: String by lazy {
        prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also { id ->
            prefs.edit { putString(KEY_DEVICE_ID, id) }
        }
    }

    override val serverUrl: HttpUrl? get() = _account.value?.serverUrl

    override val accessToken: String? get() = prefs.getString(KEY_ACCESS, null)

    override val refreshToken: String? get() = prefs.getString(KEY_REFRESH, null)

    @Volatile
    override var serviceToken: ServiceToken? = readServiceToken()
        private set

    /** Kept over logout like the server url, so logging in again doesn't need the secret again. */
    @Synchronized
    fun setServiceToken(token: ServiceToken?) {
        prefs.edit(commit = true) {
            putString(KEY_ACCESS_HOST, token?.host)
            putString(KEY_ACCESS_CLIENT_ID, token?.clientId)
            putString(KEY_ACCESS_CLIENT_SECRET, token?.clientSecret)
        }
        serviceToken = token
    }

    @Synchronized
    override fun onTokensRefreshed(accessToken: String, refreshToken: String?) {
        prefs.edit(commit = true) {
            putString(KEY_ACCESS, accessToken)
            putString(KEY_REFRESH, refreshToken)
        }
    }

    /** Keeps [lastUserId], so progress that wasn't sent yet survives until the same user logs in again. */
    @Synchronized
    override fun onAuthLost() {
        prefs.edit(commit = true) {
            remove(KEY_ACCESS)
            remove(KEY_REFRESH)
        }
        _account.value = null
    }

    @Synchronized
    fun login(account: Account, accessToken: String, refreshToken: String?) {
        prefs.edit(commit = true) {
            putString(KEY_SERVER, account.serverUrl.toString())
            putString(KEY_USER_ID, account.userId)
            putString(KEY_USERNAME, account.username)
            putString(KEY_DEFAULT_LIBRARY, account.defaultLibraryId)
            putString(KEY_ACCESS, accessToken)
            putString(KEY_REFRESH, refreshToken)
        }
        _account.value = account
    }

    @Synchronized
    fun logout() {
        prefs.edit(commit = true) {
            remove(KEY_USER_ID)
            remove(KEY_ACCESS)
            remove(KEY_REFRESH)
        }
        _account.value = null
    }

    /** The last server, prefilled on the login screen. */
    val lastServerUrl: String? get() = prefs.getString(KEY_SERVER, null)

    /** The user whose data is still stored, null after a logout. */
    val lastUserId: String? get() = prefs.getString(KEY_USER_ID, null)
    val lastUsername: String? get() = prefs.getString(KEY_USERNAME, null)

    private fun readAccount(): Account? {
        val server = prefs.getString(KEY_SERVER, null)?.toHttpUrlOrNull() ?: return null
        val userId = prefs.getString(KEY_USER_ID, null) ?: return null
        if (accessToken == null) return null
        return Account(
            serverUrl = server,
            userId = userId,
            username = prefs.getString(KEY_USERNAME, null).orEmpty(),
            defaultLibraryId = prefs.getString(KEY_DEFAULT_LIBRARY, null),
        )
    }

    private fun readServiceToken(): ServiceToken? = ServiceToken(
        host = prefs.getString(KEY_ACCESS_HOST, null) ?: return null,
        clientId = prefs.getString(KEY_ACCESS_CLIENT_ID, null) ?: return null,
        clientSecret = prefs.getString(KEY_ACCESS_CLIENT_SECRET, null) ?: return null,
    )

    private companion object {
        const val KEY_SERVER = "server_url"
        const val KEY_USER_ID = "user_id"
        const val KEY_USERNAME = "username"
        const val KEY_DEFAULT_LIBRARY = "default_library"
        const val KEY_ACCESS = "access_token"
        const val KEY_REFRESH = "refresh_token"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_ACCESS_HOST = "cf_access_host"
        const val KEY_ACCESS_CLIENT_ID = "cf_access_client_id"
        const val KEY_ACCESS_CLIENT_SECRET = "cf_access_client_secret"
    }
}
