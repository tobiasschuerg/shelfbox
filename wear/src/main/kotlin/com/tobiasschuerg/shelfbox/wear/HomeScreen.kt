package com.tobiasschuerg.shelfbox.wear

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.FiberNew
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.media3.common.MediaItem
import androidx.wear.compose.material3.MaterialTheme
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.common.R as CommonR
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.MediaId
import com.tobiasschuerg.shelfbox.playback.asString
import com.tobiasschuerg.shelfbox.ui.MediaConnection
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge

/** The tabs of the browse tree below each other. */
@Composable
fun HomeScreen(connection: MediaConnection, onOpen: (MediaItem) -> Unit, onOpenPlayer: () -> Unit, onOpenSettings: () -> Unit) {
    val root = MediaId.Root.asString()
    var tabs by remember { mutableStateOf(connection.lastChildren(root).orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val repository = LocalContext.current.dataGraph.repository
    // The titles of the tabs count what is left to play
    LaunchedEffect(Unit) { merge(repository.changes, repository.progress.drop(1)).collect { reload++ } }
    LaunchedEffect(connection.browser, reload) {
        if (connection.browser == null) return@LaunchedEffect
        catching { connection.children(root) }
            .onSuccess { tabs = it; error = null }
            .onFailure { error = it.message }
    }

    ListScreen(stringResource(CommonR.string.app_name)) { spec ->
        if (connection.hasItem) {
            item {
                Row(
                    spec,
                    connection.currentSession?.session?.displayTitle ?: connection.metadata.title?.toString().orEmpty(),
                    stringResource(CommonR.string.now_playing),
                    Icons.Default.GraphicEq,
                    highlighted = true,
                    onClick = onOpenPlayer,
                )
            }
        }
        items(tabs.size, key = { tabs[it].mediaId }) { index ->
            Row(spec, tabs[index].mediaMetadata.title.toString(), icon = iconOf(tabs[index])) { onOpen(tabs[index]) }
        }
        error?.let { message ->
            item { Note(spec, stringResource(CommonR.string.load_error, message), MaterialTheme.colorScheme.error) }
            item { Row(spec, stringResource(CommonR.string.retry)) { reload++ } }
        }
        item { Row(spec, stringResource(CommonR.string.settings), icon = Icons.Default.Settings, onClick = onOpenSettings) }
    }
}

private fun iconOf(tab: MediaItem): ImageVector = when (MediaId.parse(tab.mediaId)) {
    MediaId.ContinueListening -> Icons.Default.PlayCircle
    MediaId.NewEpisodes -> Icons.Default.FiberNew
    MediaId.Downloads -> Icons.Default.DownloadDone
    else -> Icons.AutoMirrored.Filled.LibraryBooks
}
