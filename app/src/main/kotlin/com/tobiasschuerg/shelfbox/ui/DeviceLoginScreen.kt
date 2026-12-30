package com.tobiasschuerg.shelfbox.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tobiasschuerg.shelfbox.AccountActions
import com.tobiasschuerg.shelfbox.LoginResult
import com.tobiasschuerg.shelfbox.SendLogin
import com.tobiasschuerg.shelfbox.common.R
import com.tobiasschuerg.shelfbox.data.dataGraph
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Logs the watch or TV called [name] in to the server of this phone, with a session of its own that goes there with
 * [send]. [noAnswer] is the error when it didn't arrive. With [askAddress] the device can use another address of the
 * server than this phone, for one that never leaves the home network.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceLoginScreen(
    name: String,
    summary: String,
    @StringRes noAnswer: Int,
    send: SendLogin,
    onClose: () -> Unit,
    askAddress: Boolean = false,
) {
    val context = LocalContext.current
    val graph = context.dataGraph
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    var connected by remember { mutableStateOf<LoginResult.Connected?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    // Null until it was changed
    var address by rememberSaveable { mutableStateOf<String?>(null) }
    var username by rememberSaveable { mutableStateOf(graph.accounts.lastUsername.orEmpty()) }
    val password = remember { TextFieldState() }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<LoginResult?>(null) }
    val openIdFinishing by AccountActions.openIdFinishing.collectAsStateWithLifecycle()
    val openIdOutcome by AccountActions.deviceOutcome.collectAsStateWithLifecycle()
    val shown = result ?: openIdOutcome
    val working = busy || openIdFinishing

    fun close() {
        AccountActions.clearDeviceOutcome()
        onClose()
    }
    BackHandler(onBack = ::close)

    LaunchedEffect(attempt) {
        busy = true
        val found = AccountActions(graph).connectForDevice()
        if (found is LoginResult.Connected) connected = found else result = found
        busy = false
    }

    fun run(action: suspend AccountActions.() -> LoginResult) {
        if (working) return
        busy = true
        result = null
        AccountActions.clearDeviceOutcome()
        scope.launch {
            var outcome = AccountActions(graph).action()
            if (outcome is LoginResult.OpenIdStarted) {
                try {
                    CustomTabsIntent.Builder().build().launchUrl(context, outcome.url.toUri())
                } catch (_: ActivityNotFoundException) {
                    outcome = LoginResult.NoBrowser
                }
            }
            // How the sign-in in the browser ends comes from deviceOutcome
            result = outcome.takeUnless { it is LoginResult.OpenIdStarted }
            busy = false
        }
    }

    /**
     * Logs in at the address of this phone, only the device gets the other one: OpenID providers just know the public
     * one. Checks it first, a typo would leave the device with a login that doesn't work.
     */
    fun login(server: String, action: suspend AccountActions.(SendLogin) -> LoginResult) = run {
        val other = address?.trim()?.takeIf { askAddress && it.isNotEmpty() && it != server.removeSuffix("/") }
        val found = other?.let { connectForDevice(it) }
        when (found) {
            null -> action(send)
            is LoginResult.Connected -> action { login -> send(login.at(found.server.toHttpUrl())) }
            else -> found
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.device_login_on, name)) },
                navigationIcon = { IconButton(onClick = ::close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (shown == LoginResult.Success) {
                Text(stringResource(R.string.device_login_done, name), style = MaterialTheme.typography.titleMedium)
                Button(onClick = ::close, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.back)) }
                return@Column
            }
            Text(summary)
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            shown?.let { loginErrorMessage(resources, it, noAnswer) }?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            val server = connected
            if (server == null) {
                if (!working) {
                    Button(
                        onClick = {
                            result = null
                            attempt++
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.retry)) }
                }
                return@Column
            }
            if (askAddress) {
                OutlinedTextField(
                    value = address ?: server.server.removeSuffix("/"),
                    onValueChange = { address = it },
                    label = { Text(stringResource(R.string.login_server)) },
                    supportingText = { Text(stringResource(R.string.device_login_address_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(server.server.removeSuffix("/"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Old servers don't list their methods, offer both then
            if (server.authMethods.isEmpty() || "local" in server.authMethods) {
                val submit = { login(server.server) { send -> loginDevice(server.server, username, password.text.toString(), send) } }
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(stringResource(R.string.login_username)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedSecureTextField(
                    state = password,
                    label = { Text(stringResource(R.string.login_password)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    onKeyboardAction = { submit() },
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = submit, enabled = !working && username.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.login_button))
                }
            }
            if (server.authMethods.isEmpty() || "openid" in server.authMethods) {
                OutlinedButton(onClick = { login(server.server) { send -> startOpenId(server.server, send) } }, enabled = !working, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.login_openid_button))
                }
            }
        }
    }
}
