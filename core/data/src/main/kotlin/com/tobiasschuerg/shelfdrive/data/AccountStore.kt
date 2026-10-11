package com.tobiasschuerg.shelfdrive.data

import android.content.Context
import androidx.core.content.edit
import com.tobiasschuerg.shelfdrive.api.AuthStore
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
    val deviceId: String
        get() = prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also { id ->
            prefs.edit { putString(KEY_DEVICE_ID, id) }
        }

    override val serverUrl: HttpUrl? get() = _account.value?.serverUrl

    override val accessToken: String? get() = prefs.getString(KEY_ACCESS, null)

    override val refreshToken: String? get() = prefs.getString(KEY_REFRESH, null)

    @Synchronized
    override fun onTokensRefreshed(accessToken: String, refreshToken: String?) {
        prefs.edit(commit = true) {
            putString(KEY_ACCESS, accessToken)
            putString(KEY_REFRESH, refreshToken)
        }
    }

    override fun onAuthLost() = logout()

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
    val lastUsername: String? get() = prefs.getString(KEY_USERNAME, null)

    private fun readAccount(): Account? {
        val server = prefs.getString(KEY_SERVER, null)?.toHttpUrlOrNull() ?: return null
        val userId = prefs.getString(KEY_USER_ID, null) ?: return null
        return Account(
            serverUrl = server,
            userId = userId,
            username = prefs.getString(KEY_USERNAME, null).orEmpty(),
            defaultLibraryId = prefs.getString(KEY_DEFAULT_LIBRARY, null),
        )
    }

    private companion object {
        const val KEY_SERVER = "server_url"
        const val KEY_USER_ID = "user_id"
        const val KEY_USERNAME = "username"
        const val KEY_DEFAULT_LIBRARY = "default_library"
        const val KEY_ACCESS = "access_token"
        const val KEY_REFRESH = "refresh_token"
        const val KEY_DEVICE_ID = "device_id"
    }
}
