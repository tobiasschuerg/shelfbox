package com.tobiasschuerg.shelfbox.wear

import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.currentBackStackEntryAsState
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.tobiasschuerg.shelfbox.LocalNetwork
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.ui.MediaConnection

class WearActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WearTheme {
                AppScaffold {
                    val account by dataGraph.accounts.account.collectAsStateWithLifecycle()
                    if (account == null) LoginScreen() else MainContent()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as WearApp).wifi.retry()
    }
}

private object Routes {
    const val HOME = "home"
    const val PLAYER = "player"
    const val PLAYER_OPTIONS = "player/options"
    const val SETTINGS = "settings"
    const val LIST = "list/{id}?title={title}"

    // Media ids contain slashes
    fun list(id: String, title: String) = "list/${Uri.encode(id)}?title=${Uri.encode(title)}"
}

@Composable
private fun MainContent() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val connection = remember { MediaConnection(context.applicationContext) }
    val nav = rememberSwipeDismissableNavController()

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
            // Not asked for yet when the login came from the phone
            val host = context.dataGraph.accounts.serverUrl?.host
            if (host != null && LocalNetwork.needsPermission(context, host)) add(LocalNetwork.PERMISSION)
        }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }

    // The player shows errors itself, but closes when a title can't be opened at all
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    LaunchedEffect(connection.error, route) {
        val error = connection.error
        if (error != null && route != Routes.PLAYER) Toast.makeText(context, error, Toast.LENGTH_LONG).show()
    }

    val openPlayer = { nav.navigate(Routes.PLAYER) { launchSingleTop = true } }
    val play = { item: MediaItem ->
        connection.play(item)
        openPlayer()
    }
    val open = { item: MediaItem -> nav.navigate(Routes.list(item.mediaId, item.mediaMetadata.title?.toString().orEmpty())) }

    SwipeDismissableNavHost(nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(connection, onOpen = open, onOpenPlayer = openPlayer, onOpenSettings = { nav.navigate(Routes.SETTINGS) })
        }
        composable(Routes.LIST) { entry ->
            MediaList(
                connection = connection,
                parentId = entry.arguments?.getString("id").orEmpty(),
                title = entry.arguments?.getString("title").orEmpty(),
                onOpen = open,
                onPlay = play,
            )
        }
        composable(Routes.PLAYER) {
            PlayerScreen(
                connection,
                onOpenOptions = { nav.navigate(Routes.PLAYER_OPTIONS) },
                onClose = { if (nav.currentDestination?.route == Routes.PLAYER) nav.popBackStack() },
            )
        }
        composable(Routes.PLAYER_OPTIONS) { PlayerOptionsScreen(connection, onDone = { nav.popBackStack() }) }
        composable(Routes.SETTINGS) { SettingsScreen() }
    }
}
