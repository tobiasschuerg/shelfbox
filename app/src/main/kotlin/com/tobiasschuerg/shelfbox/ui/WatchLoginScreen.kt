package com.tobiasschuerg.shelfbox.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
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
import com.tobiasschuerg.shelfbox.Watch
import com.tobiasschuerg.shelfbox.WatchConnection
import com.tobiasschuerg.shelfbox.common.R
import com.tobiasschuerg.shelfbox.data.dataGraph
import kotlinx.coroutines.launch

/** Logs [watch] in to the server of this phone, with a session of its own. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchLoginScreen(watch: Watch, onClose: () -> Unit) {
    val context = LocalContext.current
    val graph = context.dataGraph
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val send: SendLogin = remember(watch) { WatchConnection(context).let { connection -> { login -> connection.send(watch, login) } } }

    var connected by remember { mutableStateOf<LoginResult.Connected?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var username by rememberSaveable { mutableStateOf(graph.accounts.lastUsername.orEmpty()) }
    val password = remember { TextFieldState() }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<LoginResult?>(null) }
    val openIdFinishing by AccountActions.openIdFinishing.collectAsStateWithLifecycle()
    val openIdOutcome by AccountActions.watchOutcome.collectAsStateWithLifecycle()
    val shown = result ?: openIdOutcome
    val working = busy || openIdFinishing

    fun close() {
        AccountActions.clearWatchOutcome()
        onClose()
    }
    BackHandler(onBack = ::close)

    LaunchedEffect(attempt) {
        busy = true
        val found = AccountActions(graph).connectForWatch()
        if (found is LoginResult.Connected) connected = found else result = found
        busy = false
    }

    fun run(action: suspend AccountActions.() -> LoginResult) {
        if (working) return
        busy = true
        result = null
        AccountActions.clearWatchOutcome()
        scope.launch {
            var outcome = AccountActions(graph).action()
            if (outcome is LoginResult.OpenIdStarted) {
                try {
                    CustomTabsIntent.Builder().build().launchUrl(context, outcome.url.toUri())
                } catch (_: ActivityNotFoundException) {
                    outcome = LoginResult.NoBrowser
                }
            }
            // How the sign-in in the browser ends comes from watchOutcome
            result = outcome.takeUnless { it is LoginResult.OpenIdStarted }
            busy = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.watch_login_on, watch.name)) },
                navigationIcon = { IconButton(onClick = ::close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (shown == LoginResult.Success) {
                Text(stringResource(R.string.watch_login_done, watch.name), style = MaterialTheme.typography.titleMedium)
                Button(onClick = ::close, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.back)) }
                return@Column
            }
            Text(stringResource(R.string.watch_login_summary))
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            shown?.let { loginErrorMessage(resources, it) }?.let { Text(it, color = MaterialTheme.colorScheme.error) }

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
            Text(server.server.removeSuffix("/"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Old servers don't list their methods, offer both then
            if (server.authMethods.isEmpty() || "local" in server.authMethods) {
                val submit = { run { loginWatch(server.server, username, password.text.toString(), send) } }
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
                OutlinedButton(onClick = { run { startOpenId(server.server, send) } }, enabled = !working, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.login_openid_button))
                }
            }
        }
    }
}
