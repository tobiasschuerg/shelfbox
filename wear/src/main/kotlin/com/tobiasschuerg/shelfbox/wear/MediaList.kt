package com.tobiasschuerg.shelfbox.wear

import android.util.Log
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Folder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import coil3.compose.AsyncImage
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.common.R as CommonR
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.DownloadState
import com.tobiasschuerg.shelfbox.playback.MediaId
import com.tobiasschuerg.shelfbox.playback.PlaybackGraph
import com.tobiasschuerg.shelfbox.ui.ItemState
import com.tobiasschuerg.shelfbox.ui.MediaConnection
import com.tobiasschuerg.shelfbox.ui.uniqueKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MediaList(
    connection: MediaConnection,
    parentId: String,
    title: String,
    onOpen: (MediaItem) -> Unit,
    onPlay: (MediaItem) -> Unit,
) {
    var items by remember(parentId) { mutableStateOf(connection.lastChildren(parentId)) }
    var error by remember(parentId) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var menuFor by remember { mutableStateOf<MediaItem?>(null) }
    var menuOpen by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val app = context.applicationContext as WearApp
    val downloads by PlaybackGraph.get(context).downloads.states.collectAsStateWithLifecycle()
    val wifi by app.wifi.ready.collectAsStateWithLifecycle()
    val completed = downloads.count { it.value == DownloadState.Completed }
    // Lists come from the cache first, reload when the background refresh brought something new
    LaunchedEffect(Unit) { context.dataGraph.repository.changes.collect { reload++ } }
    LaunchedEffect(Unit) { context.dataGraph.repository.progress.drop(1).collect { reload++ } }
    LaunchedEffect(parentId, reload, completed, connection.browser) {
        if (connection.browser == null) return@LaunchedEffect
        catching { connection.children(parentId) }
            .onSuccess { items = it; error = null }
            .onFailure { error = it.message }
    }

    val list = items
    val keys = remember(list) { uniqueKeys(list.orEmpty().map { it.mediaId }) }
    if (list == null && error == null) {
        Loading()
    } else {
        ListScreen(title) { spec ->
            when {
                list == null -> {
                    item { Note(spec, stringResource(CommonR.string.load_error, error.orEmpty()), MaterialTheme.colorScheme.error) }
                    item { Row(spec, stringResource(CommonR.string.retry)) { reload++ } }
                }

                list.isEmpty() -> item { Note(spec, stringResource(CommonR.string.empty_list)) }
                else -> items(list.size, key = { keys[it] }) { index ->
                    val item = list[index]
                    val id = MediaId.parse(item.mediaId)
                    val playable = id as? MediaId.Playable
                    MediaRow(
                        spec = spec,
                        item = item,
                        isCurrent = playable != null && id == connection.mediaId?.let(MediaId::parse),
                        download = playable?.let { downloads[it] },
                        wifi = wifi,
                        onClick = { if (item.mediaMetadata.isPlayable == true) onPlay(item) else onOpen(item) },
                        onLongClick = playable?.let {
                            {
                                menuFor = item
                                menuOpen = true
                            }
                        },
                    )
                }
            }
        }
    }

    // Keeps its content while it fades out
    menuFor?.let { item ->
        ItemMenu(item, menuOpen, downloads, onDismiss = { menuOpen = false }, onPlay = { onPlay(item) }, onChanged = { reload++ })
    }
}

@Composable
private fun TransformingLazyColumnItemScope.MediaRow(
    spec: TransformationSpec,
    item: MediaItem,
    isCurrent: Boolean,
    download: DownloadState?,
    wifi: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val metadata = item.mediaMetadata
    val finished = ItemState.of(item, isCurrent, null).finished
    val status = when (download) {
        is DownloadState.Running ->
            if (wifi) stringResource(R.string.downloading, (download.percent * 100).toInt()) else stringResource(R.string.waiting_for_wifi)

        DownloadState.Failed -> stringResource(CommonR.string.download_failed)
        else -> null
    }
    // The subtitle has the remaining time already
    val detail = listOfNotNull(
        status,
        if (finished) stringResource(CommonR.string.finished) else null,
        metadata.subtitle?.toString()?.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
    Button(
        onClick = onClick,
        onLongClick = onLongClick,
        onLongClickLabel = stringResource(CommonR.string.more_options),
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
        transformation = SurfaceTransformation(spec),
        colors = ButtonDefaults.filledTonalButtonColors(),
        icon = {
            if (metadata.artworkUri == null) {
                Icon(Icons.Default.Folder, null)
            } else {
                AsyncImage(
                    metadata.artworkUri,
                    null,
                    Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentScale = ContentScale.Crop,
                )
            }
        },
        secondaryLabel = if (detail.isEmpty() && download != DownloadState.Completed) null else ({
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (download == DownloadState.Completed) {
                    Icon(Icons.Default.DownloadDone, stringResource(CommonR.string.downloaded), Modifier.size(14.dp))
                }
                Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }),
        label = {
            Text(
                metadata.title?.toString().orEmpty(),
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                // Episodes often only differ at the end
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

/** What a long press on a title offers. */
@OptIn(UnstableApi::class)
@Composable
private fun ItemMenu(
    item: MediaItem,
    visible: Boolean,
    states: Map<MediaId.Playable, DownloadState>,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onChanged: () -> Unit,
) {
    val id = MediaId.parse(item.mediaId) as? MediaId.Playable ?: return
    val context = LocalContext.current
    val resources = LocalResources.current
    val graph = context.dataGraph
    val downloads = PlaybackGraph.get(context).downloads
    val status = item.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, -1)
    val finished = status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED
    val started = finished || status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED

    // Not in the scope of the screen, which the user may leave right away
    fun change(block: suspend () -> Unit) {
        onDismiss()
        graph.scope.launch {
            catching { block() }.onFailure { e ->
                Log.w("MediaList", "Changing $id failed", e)
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, resources.getString(CommonR.string.load_error, e.message), Toast.LENGTH_LONG).show()
                }
            }
            onChanged()
        }
    }
    OptionsDialog(
        visible = visible,
        title = item.mediaMetadata.title?.toString().orEmpty(),
        options = buildList {
            add(Option(stringResource(CommonR.string.play)) {
                onDismiss()
                onPlay()
            })
            val state = states[id] ?: DownloadState.None
            if (state == DownloadState.None || state == DownloadState.Failed) {
                add(Option(stringResource(CommonR.string.download)) { change { downloads.download(id) } })
            }
            if (state != DownloadState.None) {
                add(Option(stringResource(CommonR.string.remove_download)) { change { downloads.remove(id) } })
            }
            add(Option(stringResource(if (finished) CommonR.string.mark_unfinished else CommonR.string.mark_finished)) {
                change { graph.repository.markFinished(id.itemId, id.episodeId, !finished) }
            })
            if (started) {
                add(Option(stringResource(CommonR.string.reset_progress)) { change { graph.repository.resetProgress(id.itemId, id.episodeId) } })
            }
        },
        onDismiss = onDismiss,
    )
}
