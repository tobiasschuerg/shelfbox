package com.tobiasschuerg.shelfbox.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.FiberNew
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ModalNavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.NavigationDrawerScope
import androidx.tv.material3.Text
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.common.R as CommonR
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.MediaId
import com.tobiasschuerg.shelfbox.playback.asString
import com.tobiasschuerg.shelfbox.ui.MediaConnection
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge

private data class Entry(val id: String, val title: String)

private val EntriesSaver = listSaver<List<Entry>, String>(
    save = { entries -> entries.flatMap { listOf(it.id, it.title) } },
    restore = { saved -> saved.chunked(2) { (id, title) -> Entry(id, title) } },
)

private const val SETTINGS = "settings"

private val CLOSED_DRAWER_WIDTH = 80.dp

/** The tabs of the browse tree in a drawer on the left, with the opened one next to it. */
@Composable
fun HomeScreen(connection: MediaConnection, onPlay: (MediaItem) -> Unit, onOpenPlayer: () -> Unit) {
    var tabs by remember { mutableStateOf(tabsOf(connection.lastChildren(MediaId.Root.asString()).orEmpty())) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var stack by rememberSaveable(stateSaver = EntriesSaver) { mutableStateOf(emptyList()) }
    val listStates = rememberSaveableStateHolder()
    var refreshKey by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }

    var reload by remember { mutableIntStateOf(0) }
    val repository = LocalContext.current.dataGraph.repository
    // The titles of the tabs count what is left to play
    LaunchedEffect(Unit) { merge(repository.changes, repository.progress.drop(1)).collect { reload++ } }
    LaunchedEffect(connection.browser, refreshKey, reload) {
        if (connection.browser == null) return@LaunchedEffect
        catching { connection.children(MediaId.Root.asString()) }
            .onSuccess { tabs = tabsOf(it); error = null }
            .onFailure { error = it.message }
    }

    val firstTab = tabs.firstOrNull()?.mediaId
    val section = selected ?: firstTab

    fun open(id: String?) {
        selected = id
        stack = emptyList()
    }

    // Back leads up through the folders, then to the first tab, and only from there out of the app
    BackHandler(enabled = stack.isNotEmpty() || section != firstTab) {
        if (stack.isNotEmpty()) stack = stack.dropLast(1) else open(null)
    }

    val selectedItem = remember { FocusRequester() }
    // Opens in front of the titles, so they stay where they are
    ModalNavigationDrawer(
        drawerContent = {
            Column(
                Modifier
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(start = 12.dp, end = 12.dp, top = SAFE_VERTICAL, bottom = SAFE_VERTICAL)
                    // Comes in at the opened tab, not at the one next to the focused title
                    .focusProperties { onEnter = { selectedItem.requestFocus() } }
                    .focusGroup()
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (connection.hasItem) {
                    DrawerItem(stringResource(CommonR.string.now_playing), Icons.Default.GraphicEq, selected = false, onClick = onOpenPlayer)
                }
                Spacer(Modifier.weight(1f))
                tabs.forEach { tab ->
                    DrawerItem(
                        tab.mediaMetadata.title.toString(),
                        iconOf(tab),
                        selected = tab.mediaId == section,
                        modifier = if (tab.mediaId == section) Modifier.focusRequester(selectedItem) else Modifier,
                        onClick = { open(tab.mediaId) },
                    )
                }
                Spacer(Modifier.weight(1f))
                DrawerItem(
                    stringResource(CommonR.string.settings),
                    Icons.Default.Settings,
                    selected = section == SETTINGS,
                    modifier = if (section == SETTINGS || section == null) Modifier.focusRequester(selectedItem) else Modifier,
                    onClick = { open(SETTINGS) },
                )
            }
        },
    ) {
        val current = stack.lastOrNull()
        val tab = tabs.firstOrNull { it.mediaId == section }
        val parentId = current?.id ?: tab?.mediaId
        Column(Modifier.fillMaxSize().padding(start = CLOSED_DRAWER_WIDTH + 16.dp)) {
            Text(
                current?.title ?: tab?.mediaMetadata?.title?.toString() ?: if (section == SETTINGS) stringResource(CommonR.string.settings) else "",
                Modifier.padding(start = 16.dp, top = SAFE_VERTICAL, end = SAFE_HORIZONTAL, bottom = 4.dp),
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            when {
                section == SETTINGS -> SettingsScreen(onRefresh = {
                    refreshKey++
                    open(null)
                })

                parentId != null -> listStates.SaveableStateProvider(parentId) {
                    MediaList(
                        connection = connection,
                        parentId = parentId,
                        refreshKey = refreshKey,
                        onOpen = { item -> stack = stack + Entry(item.mediaId, item.mediaMetadata.title.toString()) },
                        onPlay = onPlay,
                    )
                }

                error != null -> ErrorMessage(error.orEmpty()) { refreshKey++ }
                else -> Loading()
            }
        }
    }
}

/** The TV app doesn't download, see [TvApp]. */
private fun tabsOf(root: List<MediaItem>) = root.filter { it.mediaId != MediaId.Downloads.asString() }

private fun iconOf(tab: MediaItem): ImageVector = when (MediaId.parse(tab.mediaId)) {
    MediaId.ContinueListening -> Icons.Default.PlayCircle
    MediaId.NewEpisodes -> Icons.Default.FiberNew
    else -> Icons.AutoMirrored.Filled.LibraryBooks
}

@Composable
private fun NavigationDrawerScope.DrawerItem(
    title: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NavigationDrawerItem(
        selected = selected,
        onClick = onClick,
        // Named here too, the title is only shown while the drawer is open
        leadingContent = { Icon(icon, title) },
        modifier = modifier,
    ) { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
}
