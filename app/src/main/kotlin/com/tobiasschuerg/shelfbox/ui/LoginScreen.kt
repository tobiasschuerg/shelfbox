package com.tobiasschuerg.shelfbox.ui

import android.content.ActivityNotFoundException
import android.content.res.Resources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tobiasschuerg.shelfbox.AccountActions
import com.tobiasschuerg.shelfbox.LocalNetwork
import com.tobiasschuerg.shelfbox.LoginResult
import com.tobiasschuerg.shelfbox.R
import com.tobiasschuerg.shelfbox.api.AbsApi
import com.tobiasschuerg.shelfbox.data.dataGraph
import kotlinx.coroutines.launch

@Composable
fun LoginScreen() {
    val context = LocalContext.current
    val graph = context.dataGraph
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var server by rememberSaveable { mutableStateOf(graph.accounts.lastServerUrl.orEmpty()) }
    val storedServiceToken = graph.accounts.serviceToken
    var showAccess by rememberSaveable { mutableStateOf(storedServiceToken != null) }
    var accessClientId by rememberSaveable { mutableStateOf(storedServiceToken?.clientId.orEmpty()) }
    // Secrets stay out of the saved instance state, which leaves the process
    val accessClientSecret = remember { TextFieldState(storedServiceToken?.clientSecret.orEmpty()) }

    // Second step, after the server answered: its url and the login methods it offers
    var connectedServer by rememberSaveable { mutableStateOf<String?>(null) }
    var authMethods by rememberSaveable { mutableStateOf("") }

    var username by rememberSaveable { mutableStateOf(graph.accounts.lastUsername.orEmpty()) }
    val password = remember { TextFieldState() }
    // Ends together with the request, restoring it would lock the screen
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val openIdFinishing by AccountActions.openIdFinishing.collectAsStateWithLifecycle()
    val openIdOutcome by AccountActions.openIdOutcome.collectAsStateWithLifecycle()
    val shownError = error ?: openIdOutcome?.let { errorMessage(resources, it) }
    val working = busy || openIdFinishing

    fun run(action: suspend AccountActions.() -> LoginResult) {
        if (working) return
        busy = true
        error = null
        AccountActions.clearOpenIdOutcome()
        scope.launch {
            var result = AccountActions(graph).action()
            when (result) {
                is LoginResult.OpenIdStarted -> try {
                    CustomTabsIntent.Builder().build().launchUrl(context, result.url.toUri())
                } catch (_: ActivityNotFoundException) {
                    result = LoginResult.NoBrowser
                }

                is LoginResult.Connected -> {
                    connectedServer = result.server
                    authMethods = result.authMethods.joinToString(",")
                }
                else -> Unit
            }
            error = if (result == LoginResult.AccessBlocked && !showAccess) {
                showAccess = true
                resources.getString(R.string.login_access_required)
            } else {
                errorMessage(resources, result)
            }
            busy = false
        }
    }

    fun connectNow() = run { connect(server, accessClientId, accessClientSecret.text.toString()) }

    val localNetworkPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) connectNow() else error = resources.getString(R.string.login_error_local_network)
    }

    fun connect() {
        if (working) return
        val host = AbsApi.parseServerUrl(server)?.host
        scope.launch {
            if (host != null && LocalNetwork.needsPermission(context, host)) {
                localNetworkPermission.launch(LocalNetwork.PERMISSION)
            } else {
                connectNow()
            }
        }
    }

    fun submit() = connectedServer?.let { url -> run { login(url, username, password.text.toString()) } }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(32.dp))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
            Text(stringResource(R.string.login_title), style = MaterialTheme.typography.bodyLarge)
            Column(Modifier.widthIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val connected = connectedServer
                if (connected == null) {
                    OutlinedTextField(
                        value = server,
                        onValueChange = { server = it },
                        label = { Text(stringResource(R.string.login_server)) },
                        supportingText = { Text(stringResource(R.string.login_server_hint)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = if (showAccess) ImeAction.Next else ImeAction.Go,
                        ),
                        keyboardActions = KeyboardActions(onGo = { connect() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (showAccess) {
                        OutlinedTextField(
                            value = accessClientId,
                            onValueChange = { accessClientId = it },
                            label = { Text(stringResource(R.string.login_access_client_id)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedSecureTextField(
                            state = accessClientSecret,
                            label = { Text(stringResource(R.string.login_access_client_secret)) },
                            supportingText = { Text(stringResource(R.string.login_access_hint)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                            onKeyboardAction = { connect() },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    shownError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Button(
                        onClick = ::connect,
                        enabled = !working && server.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (working) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.login_connect_button))
                    }
                } else {
                    val methods = authMethods.split(',').filter { it.isNotEmpty() }
                    // Old servers don't list their methods, offer both then
                    val passwordLogin = methods.isEmpty() || "local" in methods
                    val openIdLogin = methods.isEmpty() || "openid" in methods
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            connected.removeSuffix("/"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                connectedServer = null
                                error = null
                                AccountActions.clearOpenIdOutcome()
                            },
                            enabled = !working,
                        ) {
                            Text(stringResource(R.string.login_change_server))
                        }
                    }
                    if (passwordLogin) {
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
                    }
                    shownError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (passwordLogin) {
                        Button(
                            onClick = { submit() },
                            enabled = !working && username.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (working) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.login_button))
                        }
                    }
                    if (openIdLogin) {
                        val onlyOpenId = !passwordLogin
                        val openId = { run { startOpenId(connected) } }
                        if (onlyOpenId) {
                            Button(onClick = openId, enabled = !working, modifier = Modifier.fillMaxWidth()) {
                                if (working) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.login_openid_button))
                            }
                        } else {
                            OutlinedButton(onClick = openId, enabled = !working, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.login_openid_button))
                            }
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.login_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun errorMessage(resources: Resources, result: LoginResult): String? = when (result) {
    LoginResult.Success, is LoginResult.OpenIdStarted, is LoginResult.Connected -> null
    LoginResult.InvalidUrl -> resources.getString(R.string.login_error_url)
    LoginResult.WrongCredentials -> resources.getString(R.string.login_error_credentials)
    LoginResult.AccessBlocked -> resources.getString(R.string.login_error_access)
    is LoginResult.Unreachable -> resources.getString(R.string.login_error_unreachable, result.reason)
    LoginResult.NoBrowser -> resources.getString(R.string.login_error_no_browser)
    LoginResult.OpenIdUnavailable -> resources.getString(R.string.login_error_openid_unavailable)
    LoginResult.OpenIdRedirectNotAllowed -> resources.getString(R.string.login_error_openid_redirect, AccountActions.OPENID_REDIRECT_URI)
    LoginResult.OpenIdExpired -> resources.getString(R.string.login_error_openid_expired)
}
