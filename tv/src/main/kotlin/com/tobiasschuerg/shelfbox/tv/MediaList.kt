package com.tobiasschuerg.shelfbox.tv

import androidx.annotation.OptIn
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.StandardCardContainer
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.common.R
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.MediaId
import com.tobiasschuerg.shelfbox.ui.MediaConnection
import com.tobiasschuerg.shelfbox.ui.uniqueKeys
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Some TVs cut off the edges of the picture. */
val SAFE_HORIZONTAL = 48.dp
val SAFE_VERTICAL = 27.dp

/** Covers next to each other for books and shows, rows for episodes, which share a cover, and for plain folders. */
internal fun showsCovers(parent: MediaId?, hasCover: List<Boolean>): Boolean = when (parent) {
    is MediaId.Show, MediaId.NewEpisodes, MediaId.Libraries -> false
    // The "last opened" shortcut has a cover also between folders without one
    else -> hasCover.count { it } * 2 > hasCover.size
}

/** Where the focus belongs in a list with these [keys]: where it was, or in its place when that title is gone. */
internal fun focusTarget(keys: List<String>, focusedKey: String?, focusedIndex: Int): Int =
    keys.indexOf(focusedKey).takeIf { it >= 0 } ?: focusedIndex.coerceIn(0, keys.lastIndex.coerceAtLeast(0))

@Composable
fun MediaList(
    connection: MediaConnection,
    parentId: String,
    refreshKey: Int,
    onOpen: (MediaItem) -> Unit,
    onPlay: (MediaItem) -> Unit,
) {
    var items by remember(parentId) { mutableStateOf(connection.lastChildren(parentId)) }
    var error by remember(parentId) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var menuFor by remember { mutableStateOf<MediaItem?>(null) }

    var focusedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var focusedIndex by rememberSaveable { mutableIntStateOf(0) }
    var hasFocus by remember { mutableStateOf(false) }
    // A list takes the focus when it opens, and again when the focused title leaves it
    var takeFocus by remember { mutableStateOf(true) }
    // Noted when that happens, Compose moves the focus to the first title in between
    var takeFocusAt by remember { mutableStateOf<Int?>(null) }
    val target = remember { FocusRequester() }
    val gridState = rememberLazyGridState()

    val context = LocalContext.current
    // Lists come from the cache first, reload when the background refresh brought something new
    LaunchedEffect(Unit) { context.dataGraph.repository.changes.collect { reload++ } }
    // Progress saved while playing, so the remaining times follow along
    LaunchedEffect(Unit) { context.dataGraph.repository.progress.drop(1).collect { reload++ } }
    LaunchedEffect(parentId, refreshKey, reload, connection.browser) {
        if (connection.browser == null) return@LaunchedEffect
        catching { connection.children(parentId) }
            .onSuccess { loaded ->
                val loadedKeys = uniqueKeys(loaded.map { it.mediaId })
                if (hasFocus && focusedKey !in loadedKeys) {
                    takeFocusAt = focusTarget(loadedKeys, focusedKey, focusedIndex)
                    takeFocus = true
                }
                items = loaded
                error = null
            }
            .onFailure { error = it.message }
    }

    val list = items
    val keys = remember(list) { uniqueKeys(list.orEmpty().map { it.mediaId }) }
    val targetIndex = takeFocusAt?.coerceAtMost(keys.lastIndex) ?: focusTarget(keys, focusedKey, focusedIndex)
    LaunchedEffect(keys, takeFocus, menuFor == null) {
        // The focus can't move while the menu is in front
        if (!takeFocus || keys.isEmpty() || menuFor != null) return@LaunchedEffect
        if (gridState.layoutInfo.visibleItemsInfo.none { it.index == targetIndex }) gridState.scrollToItem(targetIndex)
        withFrameNanos {}
        target.requestFocus()
        takeFocus = false
        takeFocusAt = null
    }

    when {
        error != null && list == null -> ErrorMessage(error.orEmpty()) { reload++ }
        list == null -> Loading()
        list.isEmpty() -> Box(Modifier.fillMaxSize()) {
            Text(stringResource(R.string.empty_list), Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        else -> {
            val covers = remember(list) { showsCovers(MediaId.parse(parentId), list.map { it.mediaMetadata.artworkUri != null }) }
            LazyVerticalGrid(
                columns = if (covers) GridCells.Adaptive(144.dp) else GridCells.Fixed(1),
                state = gridState,
                modifier = Modifier.fillMaxSize().onFocusChanged { hasFocus = it.hasFocus }.focusGroup(),
                // Leaves room for the focused title, which is drawn larger
                contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = SAFE_HORIZONTAL, bottom = SAFE_VERTICAL),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(if (covers) 20.dp else 4.dp),
            ) {
                itemsIndexed(list, key = { index, _ -> keys[index] }) { index, item ->
                    val isCurrent = MediaId.parse(item.mediaId) == connection.mediaId?.let(MediaId::parse)
                    // The playing title follows the position, the list only knows the last saved progress
                    val live = if (isCurrent && connection.durationMs > 0) connection.positionMs.toFloat() / connection.durationMs else null
                    val state = ItemState.of(item, isCurrent, live)
                    val modifier = Modifier
                        .then(if (index == targetIndex) Modifier.focusRequester(target) else Modifier)
                        .onFocusChanged {
                            if (it.hasFocus) {
                                focusedKey = keys[index]
                                focusedIndex = index
                            }
                        }
                    val onClick = { if (item.mediaMetadata.isPlayable == true) onPlay(item) else onOpen(item) }
                    val onLongClick = { if (MediaId.parse(item.mediaId) is MediaId.Playable) menuFor = item else onClick() }
                    if (covers) MediaCard(item, state, onClick, onLongClick, modifier) else MediaRow(item, state, onClick, onLongClick, modifier)
                }
            }
        }
    }

    menuFor?.let { item ->
        ItemMenu(item, onDismiss = { menuFor = null }, onPlay = { onPlay(item) }, onChanged = { reload++ })
    }
}

private class ItemState(val isCurrent: Boolean, val finished: Boolean, val progress: Float?) {
    companion object {
        @OptIn(UnstableApi::class)
        fun of(item: MediaItem, isCurrent: Boolean, liveProgress: Float?): ItemState {
            val extras = item.mediaMetadata.extras
            val status = extras?.getInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, -1)
            val saved = extras?.getDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, 0.0)?.toFloat()
                ?.takeIf { status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED }
            return ItemState(
                isCurrent = isCurrent,
                finished = status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED,
                progress = (liveProgress ?: saved)?.coerceIn(0f, 1f),
            )
        }
    }
}

@Composable
private fun MediaCard(item: MediaItem, state: ItemState, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier) {
    val metadata = item.mediaMetadata
    StandardCardContainer(
        modifier = modifier,
        imageCard = { interactionSource ->
            Card(onClick = onClick, onLongClick = onLongClick, interactionSource = interactionSource) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                    if (metadata.artworkUri == null) {
                        Icon(Icons.Default.Folder, null, Modifier.align(Alignment.Center).size(48.dp))
                    } else {
                        AsyncImage(metadata.artworkUri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    if (state.finished) FinishedIcon(Modifier.align(Alignment.TopEnd).padding(6.dp))
                    state.progress?.let { Progress(it, Modifier.align(Alignment.BottomCenter)) }
                }
            }
        },
        title = {
            Text(
                metadata.title?.toString().orEmpty(),
                Modifier.fillMaxWidth().padding(top = 12.dp),
                style = MaterialTheme.typography.titleSmall,
                color = titleColor(state),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        subtitle = {
            metadata.subtitle?.let {
                Text(
                    it.toString(),
                    Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}

@Composable
private fun MediaRow(item: MediaItem, state: ItemState, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier) {
    val metadata = item.mediaMetadata
    ListItem(
        selected = false,
        scale = ListItemDefaults.scale(focusedScale = 1f),
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        headlineContent = {
            Text(
                metadata.title?.toString().orEmpty(),
                // Focused rows are light, the accent color would be hard to read there
                style = if (state.isCurrent) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                metadata.subtitle?.let { Text(it.toString(), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                state.progress?.let { Progress(it, Modifier.fillMaxWidth(0.4f)) }
            }
        },
        leadingContent = {
            if (metadata.artworkUri == null) {
                Icon(Icons.Default.Folder, null)
            } else {
                AsyncImage(
                    metadata.artworkUri,
                    null,
                    Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
        },
        trailingContent = if (state.finished) {
            { Icon(Icons.Default.CheckCircle, stringResource(R.string.finished)) }
        } else {
            null
        },
    )
}

@Composable
private fun titleColor(state: ItemState) = if (state.isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface

@Composable
private fun FinishedIcon(modifier: Modifier) {
    Icon(Icons.Default.CheckCircle, stringResource(R.string.finished), modifier, tint = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Progress(fraction: Float, modifier: Modifier) {
    LinearProgressIndicator(
        progress = { fraction },
        modifier = modifier.fillMaxWidth().height(5.dp),
        color = MaterialTheme.colorScheme.inversePrimary,
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
        strokeCap = StrokeCap.Butt,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}

/** What a long press on a title offers. */
@OptIn(UnstableApi::class)
@Composable
private fun ItemMenu(item: MediaItem, onDismiss: () -> Unit, onPlay: () -> Unit, onChanged: () -> Unit) {
    val id = MediaId.parse(item.mediaId) as? MediaId.Playable ?: return
    val repository = LocalContext.current.dataGraph.repository
    val scope = rememberCoroutineScope()
    val status = item.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, -1)
    val finished = status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED
    val started = finished || status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED

    // The menu and its scope are gone once it is dismissed
    fun change(block: suspend () -> Unit) {
        scope.launch {
            catching { block() }
            onChanged()
            onDismiss()
        }
    }
    OptionsDialog(
        title = item.mediaMetadata.title?.toString().orEmpty(),
        options = buildList {
            add(Option(stringResource(R.string.play)) {
                onDismiss()
                onPlay()
            })
            add(Option(stringResource(if (finished) R.string.mark_unfinished else R.string.mark_finished)) {
                change { repository.markFinished(id.itemId, id.episodeId, !finished) }
            })
            if (started) {
                add(Option(stringResource(R.string.reset_progress)) { change { repository.resetProgress(id.itemId, id.episodeId) } })
            }
        },
        onDismiss = onDismiss,
    )
}

@Composable
fun ErrorMessage(message: String, onRetry: () -> Unit) {
    val retry = remember { FocusRequester() }
    LaunchedEffect(Unit) { retry.requestFocus() }
    Column(
        Modifier.fillMaxSize().padding(SAFE_HORIZONTAL),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.load_error, message), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        Row(Modifier.padding(top = 16.dp)) {
            Button(onClick = onRetry, modifier = Modifier.focusRequester(retry)) { Text(stringResource(R.string.retry)) }
        }
    }
}
