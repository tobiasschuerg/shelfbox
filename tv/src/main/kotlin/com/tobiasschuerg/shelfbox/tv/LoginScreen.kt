package com.tobiasschuerg.shelfbox.tv

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.tobiasschuerg.shelfbox.AccountActions
import com.tobiasschuerg.shelfbox.LocalNetwork
import com.tobiasschuerg.shelfbox.LoginResult
import com.tobiasschuerg.shelfbox.api.AbsApi
import com.tobiasschuerg.shelfbox.common.R as CommonR
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.ui.loginErrorMessage
import kotlinx.coroutines.launch

/**
 * The same two steps as on the phone, or [PhoneLoginScreen]. OpenID only works there, TVs have no browser to sign in
 * with.
 */
@Composable
fun LoginScreen() {
    val context = LocalContext.current
    val graph = context.dataGraph
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var withPhone by rememberSaveable { mutableStateOf(false) }
    if (withPhone) {
        PhoneLoginScreen(onClose = { withPhone = false })
        return
    }
    var server by rememberSaveable { mutableStateOf(graph.accounts.lastServerUrl.orEmpty()) }
    val storedServiceToken = graph.accounts.serviceToken
    var showAccess by rememberSaveable { mutableStateOf(storedServiceToken != null) }
    var accessClientId by rememberSaveable { mutableStateOf(storedServiceToken?.clientId.orEmpty()) }
    // Secrets stay out of the saved instance state, which leaves the process
    val accessClientSecret = remember { TextFieldState(storedServiceToken?.clientSecret.orEmpty()) }

    // Second step, after the server answered
    var connectedServer by rememberSaveable { mutableStateOf<String?>(null) }
    var passwordLogin by rememberSaveable { mutableStateOf(true) }

    var username by rememberSaveable { mutableStateOf(graph.accounts.lastUsername.orEmpty()) }
    val password = remember { TextFieldState() }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    fun run(action: suspend AccountActions.() -> LoginResult) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val result = AccountActions(graph).action()
            if (result is LoginResult.Connected) {
                connectedServer = result.server
                // Old servers don't list their methods
                passwordLogin = result.authMethods.isEmpty() || "local" in result.authMethods
            }
            error = if (result == LoginResult.AccessBlocked && !showAccess) {
                showAccess = true
                resources.getString(CommonR.string.login_access_required)
            } else {
                loginErrorMessage(resources, result)
            }
            busy = false
        }
    }

    fun connectNow() = run { connect(server, accessClientId, accessClientSecret.text.toString()) }

    val localNetworkPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) connectNow() else error = resources.getString(CommonR.string.login_error_local_network)
    }

    fun connect() {
        if (busy || server.isBlank()) return
        val host = AbsApi.parseServerUrl(server)?.host
        scope.launch {
            if (host != null && LocalNetwork.needsPermission(context, host)) {
                localNetworkPermission.launch(LocalNetwork.PERMISSION)
            } else {
                connectNow()
            }
        }
    }

    val phonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) withPhone = true else error = resources.getString(R.string.login_phone_local_network)
    }

    fun openPhoneLogin() {
        if (busy) return
        error = null
        if (LocalNetwork.isPermissionMissing(context)) phonePermission.launch(LocalNetwork.PERMISSION) else withPhone = true
    }

    fun submit() {
        val url = connectedServer ?: return
        if (username.isNotBlank()) run { login(url, username, password.text.toString()) }
    }

    fun changeServer() {
        connectedServer = null
        error = null
    }

    BackHandler(enabled = connectedServer != null) { changeServer() }

    // Every step starts at its first field
    val start = remember(connectedServer) { FocusRequester() }
    LaunchedEffect(start) { start.requestFocus() }

    Row(
        Modifier.fillMaxSize().padding(horizontal = SAFE_HORIZONTAL),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 64.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(CommonR.string.app_name), style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(CommonR.string.login_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(CommonR.string.login_disclaimer),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(
            Modifier.width(420.dp).imePadding().verticalScroll(rememberScrollState()).padding(vertical = 64.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val connected = connectedServer
            if (connected == null) {
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it },
                    label = { FieldText(CommonR.string.login_server) },
                    supportingText = { FieldText(CommonR.string.login_server_hint) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = if (showAccess) ImeAction.Next else ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(onGo = { connect() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(start),
                )
                if (showAccess) {
                    OutlinedTextField(
                        value = accessClientId,
                        onValueChange = { accessClientId = it },
                        label = { FieldText(CommonR.string.login_access_client_id) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedSecureTextField(
                        state = accessClientSecret,
                        label = { FieldText(CommonR.string.login_access_client_secret) },
                        supportingText = { FieldText(CommonR.string.login_access_hint) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                        onKeyboardAction = { connect() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                ErrorText(error)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SubmitButton(stringResource(CommonR.string.login_connect_button), busy, ::connect)
                    OutlinedButton(onClick = ::openPhoneLogin) { Text(stringResource(R.string.login_with_phone)) }
                }
            } else {
                Text(connected.removeSuffix("/"), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                if (passwordLogin) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { FieldText(CommonR.string.login_username) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth().focusRequester(start),
                    )
                    OutlinedSecureTextField(
                        state = password,
                        label = { FieldText(CommonR.string.login_password) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                        onKeyboardAction = { submit() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(stringResource(R.string.login_openid_only))
                }
                ErrorText(error)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (passwordLogin) {
                        SubmitButton(stringResource(CommonR.string.login_button), busy, ::submit)
                    } else {
                        Button(onClick = ::openPhoneLogin, modifier = Modifier.focusRequester(start)) { Text(stringResource(R.string.login_with_phone)) }
                    }
                    OutlinedButton(onClick = ::changeServer) {
                        Text(stringResource(CommonR.string.login_change_server))
                    }
                }
            }
        }
    }
}

/** Inside the text fields, which come from the phone components and only pass their colors on to those. */
@Composable
private fun FieldText(text: Int) = androidx.compose.material3.Text(stringResource(text))

@Composable
private fun ErrorText(error: String?) {
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun SubmitButton(label: String, busy: Boolean, onClick: () -> Unit) {
    // Stays enabled while busy, a disabled button would lose the focus
    Button(onClick = onClick) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp) else Text(label)
    }
}
