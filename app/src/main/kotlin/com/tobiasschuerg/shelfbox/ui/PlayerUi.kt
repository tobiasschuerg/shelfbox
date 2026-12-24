package com.tobiasschuerg.shelfbox.ui

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.cast.MediaRouteButton
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import com.tobiasschuerg.shelfbox.R
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.MediaId
import com.tobiasschuerg.shelfbox.playback.PlaybackGraph
import com.tobiasschuerg.shelfbox.playback.PlayerCommands
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun MiniPlayer(connection: MediaConnection, onExpand: () -> Unit) {
    if (!connection.hasItem) return
    val metadata = connection.metadata
    val settings by LocalContext.current.dataGraph.settings.playback.collectAsStateWithLifecycle()
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.navigationBarsPadding()) {
            val duration = connection.durationMs
            LinearProgressIndicator(
                progress = { if (duration > 0) connection.positionMs.toFloat() / duration else 0f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onExpand).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AsyncImage(
                    model = metadata.artworkUri,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(4.dp)),
                )
                Column(Modifier.weight(1f)) {
                    Text(metadata.title?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    Text(
                        metadata.artist?.toString().orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { connection.skipBack() }) { Icon(Icons.Default.Replay, stringResource(R.string.skip_back, settings.skipBackSeconds)) }
                PlayPauseButton(connection)
            }
        }
    }
}

@Composable
private fun PlayPauseButton(connection: MediaConnection, large: Boolean = false) {
    val size = if (large) 72.dp else 40.dp
    FilledIconButton(onClick = connection::togglePlay, modifier = Modifier.size(size)) {
        when {
            connection.isBuffering && !connection.isPlaying -> CircularProgressIndicator(
                Modifier.size(size / 2),
                // The default is the color of the button itself
                color = LocalContentColor.current,
                strokeWidth = 2.dp,
            )
            connection.isPlaying -> Icon(Icons.Default.Pause, stringResource(R.string.pause), Modifier.size(size / 2))
            else -> Icon(Icons.Default.PlayArrow, stringResource(R.string.play), Modifier.size(size / 2))
        }
    }
}

/** The icon with the number of seconds on it, where there is one. */
private fun skipForwardIcon(seconds: Int) = when (seconds) {
    10 -> Icons.Default.Forward10
    30 -> Icons.Default.Forward30
    else -> Icons.Default.FastForward
}

/** Picks a Cast device to play on, or stops casting. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun CastButton() = MediaRouteButton()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(connection: MediaConnection, onClose: () -> Unit) {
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

    LaunchedEffect(connection.hasItem) { if (!connection.hasItem) onClose() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = { CastButton() },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AsyncImage(
                model = metadata.artworkUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)),
            )
            Text(
                session?.session?.displayTitle ?: metadata.title?.toString().orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Text(
                listOfNotNull(session?.session?.displayAuthor?.takeIf { it.isNotBlank() }, published).joinToString(" · "),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            connection.castDevice?.let { device ->
                Text(
                    stringResource(R.string.playing_on, device.ifBlank { stringResource(R.string.cast_device) }),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (chapterIndex >= 0) {
                Text(
                    chapters[chapterIndex].title.ifBlank { stringResource(R.string.chapter_of, chapterIndex + 1, chapters.size) },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                )
            }
            Seekbar(connection)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { connection.previousChapter() }) { Icon(Icons.Default.SkipPrevious, stringResource(R.string.previous_chapter)) }
                IconButton(onClick = { connection.skipBack() }) {
                    Icon(Icons.Default.Replay, stringResource(R.string.skip_back, settings.skipBackSeconds), Modifier.size(32.dp))
                }
                PlayPauseButton(connection, large = true)
                IconButton(onClick = { connection.skipForward() }) {
                    Icon(skipForwardIcon(settings.skipForwardSeconds), stringResource(R.string.skip_forward, settings.skipForwardSeconds), Modifier.size(32.dp))
                }
                IconButton(onClick = { connection.nextChapter() }) { Icon(Icons.Default.SkipNext, stringResource(R.string.next_chapter)) }
            }
            val book = session?.id as? MediaId.Book
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SpeedChip(connection)
                SleepChip(connection)
                if (book != null) AddBookmarkChip(connection, book, chapters.getOrNull(chapterIndex)?.title)
            }
            connection.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (book != null) Bookmarks(book, onSeek = connection::seekTo)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Seekbar(connection: MediaConnection) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = connection.durationMs.coerceAtLeast(1)
    val position = dragging?.let { (it * duration).toLong() } ?: connection.positionMs
    Column(Modifier.fillMaxWidth()) {
        val slider = remember { SliderState() }
        slider.value = dragging ?: (connection.positionMs.toFloat() / duration).coerceIn(0f, 1f)
        Slider(
            state = slider,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { connection.seekTo((it * duration).toLong()) }
                dragging = null
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(position), style = MaterialTheme.typography.bodySmall)
            val speed = connection.speed.coerceAtLeast(0.1f)
            Text("-" + formatTime(((duration - position) / speed).toLong()), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SpeedChip(connection: MediaConnection) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    AssistChip(
        onClick = { open = true },
        label = { Text("${connection.speed}x") },
        leadingIcon = { Icon(Icons.Default.Speed, stringResource(R.string.speed)) },
    )
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        (listOf(0.7f, 0.9f, 1.1f, 1.3f, 1.4f, 1.6f, 1.7f, 2.2f, 2.5f) + PlayerCommands.SPEEDS).sorted().distinct().forEach { speed ->
            DropdownMenuItem(
                text = { Text("${speed}x") },
                onClick = {
                    open = false
                    context.dataGraph.settings.update { it.copy(speed = speed) }
                },
            )
        }
    }
}

@Composable
private fun SleepChip(connection: MediaConnection) {
    var open by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val endsAt = connection.sleepEndsAt
    LaunchedEffect(endsAt) {
        while (endsAt != null) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    AssistChip(
        onClick = { open = true },
        label = {
            Text(
                if (endsAt == null) stringResource(R.string.sleep_timer)
                else stringResource(R.string.sleep_remaining, formatTime((endsAt - now).coerceAtLeast(0))),
            )
        },
        leadingIcon = { Icon(Icons.Default.Bedtime, null) },
    )
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        DropdownMenuItem(text = { Text(stringResource(R.string.sleep_off)) }, onClick = {
            open = false
            connection.setSleepTimer(0)
        })
        listOf(5, 10, 15, 30, 45, 60, 90).forEach { minutes ->
            DropdownMenuItem(text = { Text(stringResource(R.string.sleep_minutes, minutes)) }, onClick = {
                open = false
                connection.setSleepTimer(minutes)
            })
        }
    }
}

@Composable
private fun AddBookmarkChip(connection: MediaConnection, book: MediaId.Book, chapterTitle: String?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    AssistChip(
        onClick = {
            val seconds = (connection.positionMs / 1000).toDouble()
            val title = chapterTitle?.takeIf { it.isNotBlank() } ?: formatTime(connection.positionMs)
            scope.launch { catching { context.dataGraph.repository.addBookmark(book.itemId, seconds, title) } }
        },
        label = { Text(stringResource(R.string.add_bookmark)) },
        leadingIcon = { Icon(Icons.Default.BookmarkAdd, null) },
    )
}

@Composable
private fun Bookmarks(book: MediaId.Book, onSeek: (Long) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = context.dataGraph.repository
    val all by repository.bookmarks.collectAsStateWithLifecycle()
    LaunchedEffect(book) { repository.refreshProgress() }
    val bookmarks = all.filter { it.libraryItemId == book.itemId }.sortedBy { it.time }
    if (bookmarks.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.bookmarks),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        bookmarks.forEach { bookmark ->
            Row(
                Modifier.fillMaxWidth().clickable { onSeek((bookmark.time * 1000).toLong()) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(formatTime((bookmark.time * 1000).toLong()), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.widthIn(min = 72.dp))
                Text(bookmark.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { scope.launch { catching { repository.deleteBookmark(bookmark) } } }) {
                    Icon(Icons.Default.Close, stringResource(R.string.delete_bookmark))
                }
            }
        }
    }
}

fun formatTime(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}
