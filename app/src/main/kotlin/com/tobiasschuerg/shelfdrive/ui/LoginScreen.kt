package com.tobiasschuerg.shelfdrive.ui

import android.content.res.Resources
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.tobiasschuerg.shelfdrive.AccountActions
import com.tobiasschuerg.shelfdrive.LoginResult
import com.tobiasschuerg.shelfdrive.R
import com.tobiasschuerg.shelfdrive.data.dataGraph
import kotlinx.coroutines.launch

@Composable
fun LoginScreen() {
    val context = LocalContext.current
    val graph = context.dataGraph
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var server by rememberSaveable { mutableStateOf(graph.accounts.lastServerUrl.orEmpty()) }
    var username by rememberSaveable { mutableStateOf(graph.accounts.lastUsername.orEmpty()) }
    var password by rememberSaveable { mutableStateOf("") }
    val storedServiceToken = graph.accounts.serviceToken
    var showAccess by rememberSaveable { mutableStateOf(storedServiceToken != null) }
    var accessClientId by rememberSaveable { mutableStateOf(storedServiceToken?.clientId.orEmpty()) }
    var accessClientSecret by rememberSaveable { mutableStateOf(storedServiceToken?.clientSecret.orEmpty()) }
    var busy by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val openIdFinishing by AccountActions.openIdFinishing.collectAsState()
    val openIdOutcome by AccountActions.openIdOutcome.collectAsState()
    val shownError = error ?: openIdOutcome?.let { errorMessage(resources, it) }
    val working = busy || openIdFinishing

    fun run(action: suspend AccountActions.() -> LoginResult) {
        if (working) return
        busy = true
        error = null
        AccountActions.clearOpenIdOutcome()
        scope.launch {
            val actions = AccountActions(graph)
            actions.useServiceToken(server, accessClientId, accessClientSecret)
            val result = actions.action()
            if (result is LoginResult.OpenIdStarted) {
                CustomTabsIntent.Builder().build().launchUrl(context, result.url.toUri())
            }
            error = errorMessage(resources, result)
            busy = false
        }
    }

    fun submit() = run { login(server, username, password) }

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
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it },
                    label = { Text(stringResource(R.string.login_server)) },
                    supportingText = { Text(stringResource(R.string.login_server_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(stringResource(R.string.login_username)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.login_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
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
                    OutlinedTextField(
                        value = accessClientSecret,
                        onValueChange = { accessClientSecret = it },
                        label = { Text(stringResource(R.string.login_access_client_secret)) },
                        supportingText = { Text(stringResource(R.string.login_access_hint)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    TextButton(onClick = { showAccess = true }, modifier = Modifier.align(Alignment.End)) {
                        Text(stringResource(R.string.login_access_show))
                    }
                }
                shownError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(
                    onClick = ::submit,
                    enabled = !working && server.isNotBlank() && username.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (working) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.login_button))
                }
                OutlinedButton(
                    onClick = { run { startOpenId(server) } },
                    enabled = !working && server.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.login_openid_button))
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
    LoginResult.Success, is LoginResult.OpenIdStarted -> null
    LoginResult.InvalidUrl -> resources.getString(R.string.login_error_url)
    LoginResult.WrongCredentials -> resources.getString(R.string.login_error_credentials)
    LoginResult.AccessBlocked -> resources.getString(R.string.login_error_access)
    is LoginResult.Unreachable -> resources.getString(R.string.login_error_unreachable, result.reason)
    LoginResult.OpenIdUnavailable -> resources.getString(R.string.login_error_openid_unavailable)
    LoginResult.OpenIdRedirectNotAllowed -> resources.getString(R.string.login_error_openid_redirect, AccountActions.OPENID_REDIRECT_URI)
    LoginResult.OpenIdExpired -> resources.getString(R.string.login_error_openid_expired)
}
