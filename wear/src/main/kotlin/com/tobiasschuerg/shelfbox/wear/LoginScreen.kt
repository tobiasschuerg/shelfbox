package com.tobiasschuerg.shelfbox.wear

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import com.tobiasschuerg.shelfbox.AccountActions
import com.tobiasschuerg.shelfbox.LocalNetwork
import com.tobiasschuerg.shelfbox.LoginResult
import com.tobiasschuerg.shelfbox.api.AbsApi
import com.tobiasschuerg.shelfbox.common.R as CommonR
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.ui.loginErrorMessage
import kotlinx.coroutines.launch

/** Points to the phone app, which logs the watch in too. Typing here is for those without it, or with an iPhone. */
@Composable
fun LoginScreen() {
    var here by rememberSaveable { mutableStateOf(false) }
    if (here) {
        LoginForm(onClose = { here = false })
    } else {
        ListScreen(stringResource(CommonR.string.app_name)) { spec ->
            item { Note(spec, stringResource(R.string.login_on_phone), MaterialTheme.colorScheme.onSurface) }
            item { Row(spec, stringResource(R.string.login_here)) { here = true } }
            item { Note(spec, stringResource(CommonR.string.login_disclaimer)) }
        }
    }
}

/** The same two steps as on the TV, without OpenID: watches have no browser to sign in with. */
@Composable
private fun LoginForm(onClose: () -> Unit) {
    val context = LocalContext.current
    val graph = context.dataGraph
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val storedServiceToken = graph.accounts.serviceToken
    val server = rememberTextFieldState(graph.accounts.lastServerUrl.orEmpty())
    var showAccess by rememberSaveable { mutableStateOf(storedServiceToken != null) }
    val accessClientId = rememberTextFieldState(storedServiceToken?.clientId.orEmpty())
    // Secrets stay out of the saved instance state, which leaves the process
    val accessClientSecret = remember { TextFieldState(storedServiceToken?.clientSecret.orEmpty()) }

    // Second step, after the server answered
    var connectedServer by rememberSaveable { mutableStateOf<String?>(null) }
    var passwordLogin by rememberSaveable { mutableStateOf(true) }

    val username = rememberTextFieldState(graph.accounts.lastUsername.orEmpty())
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

    fun connectNow() = run { connect(server.text.toString(), accessClientId.text.toString(), accessClientSecret.text.toString()) }

    val localNetworkPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) connectNow() else error = resources.getString(CommonR.string.login_error_local_network)
    }

    fun connect() {
        if (busy || server.text.isBlank()) return
        val host = AbsApi.parseServerUrl(server.text.toString())?.host
        scope.launch {
            if (host != null && LocalNetwork.needsPermission(context, host)) {
                localNetworkPermission.launch(LocalNetwork.PERMISSION)
            } else {
                connectNow()
            }
        }
    }

    fun changeServer() {
        connectedServer = null
        error = null
    }

    BackHandler { if (connectedServer != null) changeServer() else onClose() }

    if (busy) {
        Loading()
        return
    }
    val connected = connectedServer
    ListScreen(stringResource(CommonR.string.login_button)) { spec ->
        if (connected == null) {
            item { Field(spec, server, stringResource(CommonR.string.login_server), KeyboardType.Uri) }
            if (showAccess) {
                item { Field(spec, accessClientId, stringResource(CommonR.string.login_access_client_id), KeyboardType.Ascii) }
                item { Field(spec, accessClientSecret, stringResource(CommonR.string.login_access_client_secret), KeyboardType.Password) }
            }
            error?.let { item { Note(spec, it, MaterialTheme.colorScheme.error) } }
            item { Row(spec, stringResource(CommonR.string.login_connect_button), highlighted = true) { connect() } }
        } else {
            item { Note(spec, connected.removeSuffix("/")) }
            if (passwordLogin) {
                item { Field(spec, username, stringResource(CommonR.string.login_username), KeyboardType.Text) }
                item { Field(spec, password, stringResource(CommonR.string.login_password), KeyboardType.Password) }
            } else {
                item { Note(spec, stringResource(R.string.login_openid_only)) }
            }
            error?.let { item { Note(spec, it, MaterialTheme.colorScheme.error) } }
            if (passwordLogin) {
                item {
                    Row(spec, stringResource(CommonR.string.login_button), highlighted = true) {
                        if (username.text.isNotBlank()) run { login(connected, username.text.toString(), password.text.toString()) }
                    }
                }
            }
            item { Row(spec, stringResource(CommonR.string.login_change_server)) { changeServer() } }
        }
    }
}

/** Wear has no text field of its own, tapping this one opens the keyboard over the whole display. */
@Composable
private fun TransformingLazyColumnItemScope.Field(spec: TransformationSpec, state: TextFieldState, label: String, type: KeyboardType) {
    val style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    val cursor = SolidColor(MaterialTheme.colorScheme.primary)
    val options = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = type, imeAction = ImeAction.Done)
    val modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }
    val color = MaterialTheme.colorScheme.surfaceContainerHigh
    // Inside the field, so tapping anywhere in the box opens the keyboard
    val decorator = TextFieldDecorator { field ->
        Box(Modifier.fillMaxWidth().background(color, RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) { field() }
    }
    Column(Modifier.fillMaxWidth().transformedHeight(this, spec)) {
        Text(label, Modifier.padding(start = 14.dp, bottom = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (type == KeyboardType.Password) {
            BasicSecureTextField(state, modifier, textStyle = style, cursorBrush = cursor, keyboardOptions = options, decorator = decorator)
        } else {
            BasicTextField(
                state,
                modifier,
                textStyle = style,
                cursorBrush = cursor,
                keyboardOptions = options,
                lineLimits = TextFieldLineLimits.SingleLine,
                decorator = decorator,
            )
        }
    }
}
