package com.tobiasschuerg.shelfbox.tv

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Surface
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.ui.MediaConnection

class TvActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvTheme {
                Surface(Modifier.fillMaxSize(), shape = RectangleShape) {
                    val account by dataGraph.accounts.account.collectAsStateWithLifecycle()
                    if (account == null) LoginScreen() else MainContent()
                }
            }
        }
    }
}

@Composable
private fun MainContent() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val connection = remember { MediaConnection(context.applicationContext) }
    // Keeps where the browser was while the player is shown
    val screenStates = rememberSaveableStateHolder()
    var showPlayer by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(connection) { onDispose { connection.release() } }
    LaunchedEffect(connection) { connection.connect() }
    LaunchedEffect(connection, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { connection.followPosition() }
    }

    // The player shows errors itself, but closes when a title can't be opened at all
    LaunchedEffect(connection.error, showPlayer) {
        val error = connection.error
        if (error != null && !showPlayer) Toast.makeText(context, error, Toast.LENGTH_LONG).show()
    }

    if (showPlayer) {
        BackHandler { showPlayer = false }
        PlayerScreen(connection, onClose = { showPlayer = false })
    } else {
        screenStates.SaveableStateProvider("home") {
            HomeScreen(
                connection = connection,
                onPlay = { item ->
                    connection.play(item)
                    showPlayer = true
                },
                onOpenPlayer = { showPlayer = true },
            )
        }
    }
}
