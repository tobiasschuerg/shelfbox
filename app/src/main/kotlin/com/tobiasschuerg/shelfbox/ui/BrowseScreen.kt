package com.tobiasschuerg.shelfbox.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import coil3.compose.AsyncImage
import com.tobiasschuerg.shelfbox.R
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.data.ProgressKey
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.AutoDownloadWorker
import com.tobiasschuerg.shelfbox.playback.DownloadState
import com.tobiasschuerg.shelfbox.playback.MediaId
import com.tobiasschuerg.shelfbox.playback.PlaybackGraph
import com.tobiasschuerg.shelfbox.playback.asString
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private data class Entry(val id: String, val title: String)

private val EntriesSaver = listSaver<List<Entry>, String>(
    save = { entries -> entries.flatMap { listOf(it.id, it.title) } },
    restore = { saved -> saved.chunked(2) { (id, title) -> Entry(id, title) } },
)

/**
 * Keys for a list with these ids. A folder can be listed twice, as the "last opened" shortcut and in its usual place,
 * and a lazy list crashes on duplicate keys.
 */
internal fun uniqueKeys(ids: List<String>): List<String> {
    val seen = HashMap<String, Int>()
    return ids.map { id ->
        val count = seen.merge(id, 1, Int::plus) ?: 1
        if (count == 1) id else "$id ($count)"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(
    connection: MediaConnection,
    onOpenSettings: () -> Unit,
    bottomBar: @Composable () -> Unit,
) {
    var tabs by remember { mutableStateOf(connection.lastChildren(MediaId.Root.asString()).orEmpty()) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var stack by rememberSaveable(stateSaver = EntriesSaver) { mutableStateOf(emptyList()) }
    val listStates = rememberSaveableStateHolder()
    var refreshKey by remember { mutableIntStateOf(0) }
    var tabError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(connection.browser, refreshKey) {
        if (connection.browser == null) return@LaunchedEffect
        catching { connection.children(MediaId.Root.asString()) }
            .onSuccess { tabs = it; tabError = null }
            .onFailure { tabError = it.message }
    }

    BackHandler(enabled = stack.isNotEmpty()) { stack = stack.dropLast(1) }

    val current = stack.lastOrNull()
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(current?.title ?: stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        if (current != null) {
                            IconButton(onClick = { stack = stack.dropLast(1) }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                            }
                        }
                    },
                    actions = {
                        CastButton()
                        IconButton(onClick = {
                            scope.launch {
                                context.dataGraph.repository.expireCache()
                                refreshKey++
                            }
                        }) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
                        IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, stringResource(R.string.settings)) }
                    },
                )
                if (current == null && tabs.isNotEmpty()) {
                    PrimaryScrollableTabRow(selectedTabIndex = selectedTab.coerceAtMost(tabs.lastIndex), edgePadding = 8.dp) {
                        tabs.forEachIndexed { index, tab ->
                            Tab(
                                selected = index == selectedTab,
                                onClick = { selectedTab = index },
                                text = { Text(tab.mediaMetadata.title.toString()) },
                            )
                        }
                    }
                }
            }
        },
        bottomBar = bottomBar,
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val parentId = current?.id ?: tabs.getOrNull(selectedTab)?.mediaId
            when {
                tabError != null && tabs.isEmpty() -> ErrorMessage(tabError.orEmpty()) { refreshKey++ }
                parentId == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                // Every list keeps its own scroll position
                else -> listStates.SaveableStateProvider(parentId) {
                    MediaList(
                        connection = connection,
                        parentId = parentId,
                        refreshKey = refreshKey,
                        onOpen = { item -> stack = stack + Entry(item.mediaId, item.mediaMetadata.title.toString()) },
                        onPlay = { item -> connection.play(item.mediaId) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaList(
    connection: MediaConnection,
    parentId: String,
    refreshKey: Int,
    onOpen: (MediaItem) -> Unit,
    onPlay: (MediaItem) -> Unit,
) {
    var items by remember(parentId) { mutableStateOf(connection.lastChildren(parentId)) }
    var error by remember(parentId) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    // Lists come from the cache first, reload when the background refresh brought something new
    LaunchedEffect(Unit) { context.dataGraph.repository.changes.collect { reload++ } }
    // Progress saved while playing, so the remaining times follow along
    LaunchedEffect(Unit) { context.dataGraph.repository.progress.drop(1).collect { reload++ } }
    LaunchedEffect(parentId, refreshKey, reload, connection.browser) {
        if (connection.browser == null) return@LaunchedEffect
        catching { connection.children(parentId) }
            .onSuccess { items = it; error = null }
            .onFailure { error = it.message }
    }
    val list = items
    val keys = remember(list) { uniqueKeys(list.orEmpty().map { it.mediaId }) }
    when {
        error != null && list == null -> ErrorMessage(error.orEmpty()) { reload++ }
        list == null -> Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
        list.isEmpty() -> Box(Modifier.fillMaxSize()) {
            Text(stringResource(R.string.empty_list), Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        else -> LazyColumn(Modifier.fillMaxSize()) {
            if (parentId == MediaId.Downloads.asString()) {
                item(key = "header") { DownloadsHeader(onChanged = { reload++ }) }
            }
            itemsIndexed(list, key = { index, _ -> keys[index] }) { _, item ->
                val isCurrent = MediaId.parse(item.mediaId) == connection.mediaId?.let(MediaId::parse)
                MediaRow(
                    item = item,
                    isCurrent = isCurrent,
                    // The playing title follows the position, the list only knows the last saved progress
                    liveProgress = if (isCurrent && connection.durationMs > 0) connection.positionMs.toFloat() / connection.durationMs else null,
                    onClick = { if (item.mediaMetadata.isPlayable == true) onPlay(item) else onOpen(item) },
                    onChanged = { reload++ },
                )
                HorizontalDivider()
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun MediaRow(item: MediaItem, isCurrent: Boolean, liveProgress: Float?, onClick: () -> Unit, onChanged: () -> Unit) {
    val metadata = item.mediaMetadata
    val extras = metadata.extras
    val status = extras?.getInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, -1) ?: -1
    val fraction = extras?.getDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, 0.0) ?: 0.0
    val playable = MediaId.parse(item.mediaId) as? MediaId.Playable
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (metadata.artworkUri != null) {
            AsyncImage(
                model = metadata.artworkUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                metadata.title?.toString().orEmpty(),
                style = MaterialTheme.typography.titleMedium,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            metadata.subtitle?.let {
                Text(it.toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            if (liveProgress != null || status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED) {
                LinearProgressIndicator(
                    progress = { (liveProgress ?: fraction.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }
        }
        if (playable != null) {
            DownloadIndicator(playable)
            if (status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED) {
                Icon(Icons.Default.CheckCircle, stringResource(R.string.finished), tint = MaterialTheme.colorScheme.primary)
            }
            ItemMenu(
                playable,
                finished = status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED,
                started = status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED ||
                    status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED,
                onChanged = onChanged,
            )
        }
    }
}

@Composable
private fun DownloadIndicator(id: MediaId.Playable) {
    val context = LocalContext.current
    val states by PlaybackGraph.get(context).downloads.states.collectAsStateWithLifecycle()
    when (val state = states[id]) {
        DownloadState.Completed -> Icon(Icons.Default.DownloadDone, stringResource(R.string.downloaded), tint = MaterialTheme.colorScheme.primary)
        is DownloadState.Running -> CircularProgressIndicator(progress = { state.percent }, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        DownloadState.Failed -> Icon(Icons.Default.ErrorOutline, stringResource(R.string.download_failed), tint = MaterialTheme.colorScheme.error)
        else -> Unit
    }
}

@Composable
private fun ItemMenu(id: MediaId.Playable, finished: Boolean, started: Boolean, onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloads = PlaybackGraph.get(context).downloads
    val states by downloads.states.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more_options)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val downloaded = states[id] != null && states[id] != DownloadState.None
            DropdownMenuItem(
                text = { Text(stringResource(if (downloaded) R.string.remove_download else R.string.download)) },
                onClick = {
                    open = false
                    scope.launch { catching { if (downloaded) downloads.remove(id) else downloads.download(id) } }
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(if (finished) R.string.mark_unfinished else R.string.mark_finished)) },
                onClick = {
                    open = false
                    scope.launch {
                        catching { context.dataGraph.repository.markFinished(id.itemId, id.episodeId, !finished) }
                        if (!finished && id is MediaId.Episode) AutoDownloadWorker.scheduleAfterPlayed(context)
                        onChanged()
                    }
                },
            )
            if (started) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.reset_progress)) },
                    onClick = {
                        open = false
                        scope.launch {
                            catching { context.dataGraph.repository.resetProgress(id.itemId, id.episodeId) }
                            onChanged()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DownloadsHeader(onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val graph = PlaybackGraph.get(context)
    val states by graph.downloads.states.collectAsStateWithLifecycle()
    val progress by context.dataGraph.repository.progress.collectAsStateWithLifecycle()
    val bytes = remember(states) { graph.downloadedBytes }
    val played = states.keys.filter { progress[ProgressKey(it.itemId, it.episodeId)]?.isFinished == true }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.downloads_storage, formatMegabytes((bytes / 1_000_000).toInt())),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedButton(
            enabled = played.isNotEmpty(),
            onClick = {
                scope.launch {
                    played.forEach { graph.downloads.remove(it) }
                    onChanged()
                }
            },
        ) { Text(stringResource(R.string.downloads_delete_played, played.size)) }
    }
    HorizontalDivider()
}

@Composable
fun ErrorMessage(message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.load_error, message), color = MaterialTheme.colorScheme.error)
        Button(onClick = onRetry, modifier = Modifier.padding(top = 12.dp)) { Text(stringResource(R.string.retry)) }
    }
}
