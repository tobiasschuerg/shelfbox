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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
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
        lifecycleScope.launch {
            AccountActions(dataGraph).finishOpenId(uri.getQueryParameter("code"), uri.getQueryParameter("state"))
        }
    }
}

private enum class Screen { Browse, NowPlaying, Settings }

@Composable
private fun MainContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connection = remember { MediaConnection(context.applicationContext, scope) }
    var screen by rememberSaveable { mutableStateOf(Screen.Browse) }

    DisposableEffect(connection) { onDispose { connection.release() } }
    LaunchedEffect(connection) { connection.connect() }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    BackHandler(enabled = screen != Screen.Browse) { screen = Screen.Browse }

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
