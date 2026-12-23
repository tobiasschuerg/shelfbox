package com.tobiasschuerg.shelfbox

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.ui.BrowseScreen
import com.tobiasschuerg.shelfbox.ui.LoginScreen
import com.tobiasschuerg.shelfbox.ui.MediaConnection
import com.tobiasschuerg.shelfbox.ui.MiniPlayer
import com.tobiasschuerg.shelfbox.ui.NowPlayingScreen
import com.tobiasschuerg.shelfbox.ui.SettingsScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ShelfTheme {
                val account by dataGraph.accounts.account.collectAsStateWithLifecycle()
                if (account == null) LoginScreen() else MainContent()
            }
        }
        if (savedInstanceState == null) handleOpenIdRedirect(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpenIdRedirect(intent)
    }

    private fun handleOpenIdRedirect(intent: Intent) {
        val uri = intent.data ?: return
        if (uri.scheme + "://" + uri.host != AccountActions.OPENID_REDIRECT_URI) return
        intent.data = null
        // The code only works once, so don't lose the login to a rotation
        dataGraph.scope.launch {
            AccountActions(dataGraph).finishOpenId(uri.getQueryParameter("code"), uri.getQueryParameter("state"))
        }
    }
}

private enum class Screen { Browse, NowPlaying, Settings }

@Composable
private fun MainContent() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val connection = remember { MediaConnection(context.applicationContext) }
    // Keeps where a screen was while another one is shown
    val screenStates = rememberSaveableStateHolder()
    var screen by rememberSaveable { mutableStateOf(Screen.Browse) }

    DisposableEffect(connection) { onDispose { connection.release() } }
    LaunchedEffect(connection) { connection.connect() }
    LaunchedEffect(connection, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { connection.followPosition() }
    }

    // Together, a second request is dropped while the first one is still open
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            // Asked for at login, but an update from a version that didn't need it skips that
            val host = context.dataGraph.accounts.serverUrl?.host
            if (host != null && LocalNetwork.needsPermission(context, host)) add(LocalNetwork.PERMISSION)
        }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }

    BackHandler(enabled = screen != Screen.Browse) { screen = Screen.Browse }

    screenStates.SaveableStateProvider(screen) {
        when (screen) {
            Screen.Browse -> BrowseScreen(
                connection = connection,
                onOpenSettings = { screen = Screen.Settings },
                bottomBar = { MiniPlayer(connection, onExpand = { screen = Screen.NowPlaying }) },
            )

            Screen.NowPlaying -> NowPlayingScreen(connection, onClose = { screen = Screen.Browse })
            Screen.Settings -> SettingsScreen(onClose = { screen = Screen.Browse })
        }
    }
}

@Composable
private fun ShelfTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}
