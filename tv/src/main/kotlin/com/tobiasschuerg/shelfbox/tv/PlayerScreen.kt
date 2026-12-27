package com.tobiasschuerg.shelfbox.tv

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.common.R as CommonR
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.MediaId
import com.tobiasschuerg.shelfbox.playback.PlaybackGraph
import com.tobiasschuerg.shelfbox.playback.PlayerCommands
import com.tobiasschuerg.shelfbox.ui.MediaConnection
import com.tobiasschuerg.shelfbox.ui.formatTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PlayerScreen(connection: MediaConnection, onClose: () -> Unit) {
    val context = LocalContext.current
    val settings by context.dataGraph.settings.playback.collectAsStateWithLifecycle()
    val metadata = connection.metadata
    val session = connection.currentSession
    val chapters = session?.chapters.orEmpty()
    val chapterIndex = session?.chapterAt(connection.positionMs) ?: -1
    // Episodes show when they came out, the session itself doesn't know
    val episode = session?.id as? MediaId.Episode
    val published by produceState<String?>(null, episode) {
        value = episode?.let { id ->
            val item = context.dataGraph.repository.cachedItem(id.itemId)
            val date = item?.media?.episodes?.firstOrNull { it.id == id.episodeId }?.let { it.publishedAt ?: it.addedAt }
            date?.takeIf { it > 0 }?.let(PlaybackGraph.get(context).browseTree.items::formatDate)
        }
    }

    // After the process was restored the connection takes a moment, only then it is known that nothing plays
    LaunchedEffect(connection.hasItem, connection.browser) { if (connection.browser != null && !connection.hasItem) onClose() }

    val playButton = remember { FocusRequester() }
    LaunchedEffect(Unit) { playButton.requestFocus() }

    Row(
        Modifier.fillMaxSize().padding(horizontal = SAFE_HORIZONTAL, vertical = SAFE_VERTICAL),
        horizontalArrangement = Arrangement.spacedBy(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            metadata.artworkUri,
            null,
            Modifier.size(320.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentScale = ContentScale.Crop,
        )
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            Text(
                session?.session?.displayTitle ?: metadata.title?.toString().orEmpty(),
                style = MaterialTheme.typography.headlineLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(session?.session?.displayAuthor?.takeIf { it.isNotBlank() }, published).joinToString(" · "),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (chapterIndex >= 0) {
                Text(
                    chapters[chapterIndex].title.ifBlank { stringResource(CommonR.string.chapter_of, chapterIndex + 1, chapters.size) },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Seekbar(connection)
            Row(
                Modifier.fillMaxWidth().keepFocusInRow(),
                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ControlButton(Icons.Default.SkipPrevious, stringResource(CommonR.string.previous_chapter)) { connection.previousChapter() }
                ControlButton(Icons.Default.FastRewind, stringResource(CommonR.string.skip_back, settings.skipBackSeconds)) { connection.skipBack() }
                PlayPauseButton(connection, Modifier.focusRequester(playButton))
                ControlButton(Icons.Default.FastForward, stringResource(CommonR.string.skip_forward, settings.skipForwardSeconds)) { connection.skipForward() }
                ControlButton(Icons.Default.SkipNext, stringResource(CommonR.string.next_chapter)) { connection.nextChapter() }
            }
            Row(Modifier.fillMaxWidth().keepFocusInRow(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
                SpeedButton(connection)
                SleepButton(connection)
                (session?.id as? MediaId.Book)?.let { BookmarksButton(connection, it, chapters.getOrNull(chapterIndex)?.title) }
            }
            connection.error?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 2) }
        }
    }
}

/** Left and right end at the last button, otherwise the focus would go on in the other row. */
private fun Modifier.keepFocusInRow() = focusProperties {
    onExit = {
        if (requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Right) cancelFocusChange()
    }
}.focusGroup()

@Composable
private fun ControlButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) { Icon(icon, description, Modifier.size(28.dp)) }
}

@Composable
private fun PlayPauseButton(connection: MediaConnection, modifier: Modifier) {
    IconButton(onClick = connection::togglePlay, modifier = modifier.size(64.dp)) {
        when {
            connection.isBuffering && !connection.isPlaying ->
                CircularProgressIndicator(Modifier.size(32.dp), color = LocalContentColor.current, strokeWidth = 3.dp)

            connection.isPlaying -> Icon(Icons.Default.Pause, stringResource(CommonR.string.pause), Modifier.size(36.dp))
            else -> Icon(Icons.Default.PlayArrow, stringResource(CommonR.string.play), Modifier.size(36.dp))
        }
    }
}

/** Left and right skip while it is focused, also repeatedly while they are held. */
@Composable
private fun Seekbar(connection: MediaConnection) {
    val duration = connection.durationMs.coerceAtLeast(1)
    val fraction = (connection.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val description = stringResource(R.string.playback_position)
    Column(
        Modifier
            .fillMaxWidth()
            .onKeyEvent { event ->
                if (event.key != Key.DirectionLeft && event.key != Key.DirectionRight) return@onKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    if (event.key == Key.DirectionLeft) connection.skipBack() else connection.skipForward()
                }
                true
            }
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            }
            .focusable(interactionSource = interactionSource),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.Center) {
            val height = if (focused) 12.dp else 6.dp
            Box(
                Modifier
                    .fillMaxWidth()
                    .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape).padding(4.dp) else Modifier)
                    .height(height)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(connection.positionMs), style = MaterialTheme.typography.bodyMedium)
            // At the playback speed, that's the time it really takes
            val remaining = ((duration - connection.positionMs) / connection.speed.coerceAtLeast(0.1f)).toLong().coerceAtLeast(0)
            Text("-" + formatTime(remaining), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun OptionsButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
        Icon(icon, null, Modifier.padding(end = 8.dp).size(ButtonDefaults.IconSize))
        Text(label, maxLines = 1)
    }
}

@Composable
private fun SpeedButton(connection: MediaConnection) {
    val settings = LocalContext.current.dataGraph.settings
    var open by remember { mutableStateOf(false) }
    val title = stringResource(CommonR.string.speed)
    OptionsButton(Icons.Default.Speed, "${connection.speed}x") { open = true }
    if (open) {
        OptionsDialog(
            title,
            PlayerCommands.SPEEDS.map { speed ->
                Option("${speed}x", selected = speed == connection.speed) {
                    open = false
                    settings.update { it.copy(speed = speed) }
                }
            },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun SleepButton(connection: MediaConnection) {
    var open by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val endsAt = connection.sleepEndsAt
    LaunchedEffect(endsAt) {
        while (endsAt != null) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    val title = stringResource(CommonR.string.sleep_timer)
    OptionsButton(
        Icons.Default.Bedtime,
        if (endsAt == null) title else stringResource(CommonR.string.sleep_remaining, formatTime((endsAt - now).coerceAtLeast(0))),
    ) { open = true }
    if (open) {
        fun choose(minutes: Int) {
            open = false
            connection.setSleepTimer(minutes)
        }
        OptionsDialog(
            title,
            listOf(Option(stringResource(CommonR.string.sleep_off), selected = endsAt == null) { choose(0) }) +
                listOf(5, 10, 15, 30, 45, 60, 90).map { minutes -> Option(stringResource(CommonR.string.sleep_minutes, minutes)) { choose(minutes) } },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun BookmarksButton(connection: MediaConnection, book: MediaId.Book, chapterTitle: String?) {
    val repository = LocalContext.current.dataGraph.repository
    val scope = rememberCoroutineScope()
    val all by repository.bookmarks.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val title = stringResource(CommonR.string.bookmarks)
    LaunchedEffect(book) { repository.refreshProgress() }
    OptionsButton(Icons.Default.Bookmarks, title) { open = true }
    if (!open) return
    val bookmarks = all.filter { it.libraryItemId == book.itemId }.sortedBy { it.time }
    val add = Option(stringResource(CommonR.string.add_bookmark_here), detail = formatTime(connection.positionMs)) {
        open = false
        val seconds = (connection.positionMs / 1000).toDouble()
        val name = chapterTitle?.takeIf { it.isNotBlank() } ?: formatTime(connection.positionMs)
        scope.launch { catching { repository.addBookmark(book.itemId, seconds, name) } }
    }
    OptionsDialog(
        title,
        listOf(add) + bookmarks.map { bookmark ->
            val positionMs = (bookmark.time * 1000).toLong()
            Option(
                bookmark.title,
                detail = formatTime(positionMs),
                onLongClick = { scope.launch { catching { repository.deleteBookmark(bookmark) } } },
            ) {
                open = false
                connection.seekTo(positionMs)
            }
        },
        onDismiss = { open = false },
        hint = if (bookmarks.isEmpty()) null else stringResource(R.string.bookmarks_hint),
    )
}
