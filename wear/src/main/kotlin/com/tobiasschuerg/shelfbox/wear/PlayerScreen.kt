package com.tobiasschuerg.shelfbox.wear

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.common.R as CommonR
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.MediaId
import com.tobiasschuerg.shelfbox.playback.PlayerCommands
import com.tobiasschuerg.shelfbox.playback.R as PlaybackR
import com.tobiasschuerg.shelfbox.ui.MediaConnection
import com.tobiasschuerg.shelfbox.ui.formatTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

@Composable
fun PlayerScreen(connection: MediaConnection, onOpenOptions: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val settings by context.dataGraph.settings.playback.collectAsStateWithLifecycle()
    val session = connection.currentSession
    val chapters = session?.chapters.orEmpty()
    val chapterIndex = session?.chapterAt(connection.positionMs) ?: -1
    val duration = connection.durationMs.coerceAtLeast(1)

    // After the process was restored the connection takes a moment, only then it is known that nothing plays
    LaunchedEffect(connection.hasItem, connection.browser) { if (connection.browser != null && !connection.hasItem) onClose() }

    // The crown changes the volume, the new one is shown for a moment
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var volume by remember { mutableStateOf<Int?>(null) }
    var volumeChanges by remember { mutableIntStateOf(0) }
    var scrolled by remember { mutableFloatStateOf(0f) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(volumeChanges) {
        delay(1_500)
        volume = null
    }

    ScreenScaffold { _ ->
        Box(
            Modifier
                .fillMaxSize()
                .onRotaryScrollEvent { event ->
                    scrolled += event.verticalScrollPixels
                    if (abs(scrolled) >= VOLUME_STEP_PIXELS) {
                        audio.adjustStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            if (sign(scrolled) > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                            0,
                        )
                        scrolled = 0f
                        volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        volumeChanges++
                    }
                    true
                }
                .focusRequester(focus)
                .focusable(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                // Keeps the first lambda, so it has to read the duration itself
                progress = { (connection.positionMs.toFloat() / connection.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxSize().padding(2.dp),
                startAngle = 300f,
                endAngle = 240f,
                colors = ProgressIndicatorDefaults.colors(
                    indicatorColor = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                strokeWidth = 4.dp,
            )
            Column(
                Modifier.fillMaxSize().padding(top = 30.dp, bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.fillMaxWidth(0.64f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        session?.session?.displayTitle ?: connection.metadata.title?.toString().orEmpty(),
                        Modifier.basicMarquee(),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                    )
                    val error = connection.error
                    val shownVolume = volume
                    Text(
                        when {
                            shownVolume != null -> stringResource(R.string.volume, shownVolume)
                            error != null -> error
                            chapterIndex >= 0 ->
                                chapters[chapterIndex].title.ifBlank { stringResource(CommonR.string.chapter_of, chapterIndex + 1, chapters.size) }

                            else -> session?.session?.displayAuthor.orEmpty()
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (error != null && shownVolume == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = if (error != null) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { connection.skipBack() }) {
                        Icon(Icons.Default.FastRewind, stringResource(CommonR.string.skip_back, settings.skipBackSeconds))
                    }
                    FilledIconButton(onClick = connection::togglePlay, modifier = Modifier.size(60.dp)) {
                        when {
                            connection.isBuffering && !connection.isPlaying -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                            connection.isPlaying -> Icon(Icons.Default.Pause, stringResource(CommonR.string.pause), Modifier.size(32.dp))
                            else -> Icon(Icons.Default.PlayArrow, stringResource(CommonR.string.play), Modifier.size(32.dp))
                        }
                    }
                    IconButton(onClick = { connection.skipForward() }) {
                        Icon(Icons.Default.FastForward, stringResource(CommonR.string.skip_forward, settings.skipForwardSeconds))
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // At the playback speed, that's the time it really takes
                    val remaining = ((duration - connection.positionMs) / connection.speed.coerceAtLeast(0.1f)).toLong().coerceAtLeast(0)
                    Text("-" + formatTime(remaining), style = MaterialTheme.typography.bodySmall)
                    IconButton(onClick = onOpenOptions) { Icon(Icons.Default.MoreHoriz, stringResource(CommonR.string.more_options)) }
                }
            }
        }
    }
}

private const val VOLUME_STEP_PIXELS = 48f

private enum class Picker { Chapters, Speed, Sleep, Bookmarks }

/** Everything that doesn't fit next to the play button. */
@Composable
fun PlayerOptionsScreen(connection: MediaConnection, onDone: () -> Unit) {
    val context = LocalContext.current
    val graph = context.dataGraph
    val session = connection.currentSession
    val chapters = session?.chapters.orEmpty()
    val chapterIndex = session?.chapterAt(connection.positionMs) ?: -1
    val book = session?.id as? MediaId.Book
    val allBookmarks by graph.repository.bookmarks.collectAsStateWithLifecycle()
    val bookmarks = allBookmarks.filter { it.libraryItemId == book?.itemId }.sortedBy { it.time }
    var picker by remember { mutableStateOf<Picker?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(book) { if (book != null) graph.repository.refreshProgress() }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val sleepEndsAt = connection.sleepEndsAt
    LaunchedEffect(sleepEndsAt) {
        while (sleepEndsAt != null) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }

    fun seekTo(positionMs: Long) {
        connection.seekTo(positionMs)
        picker = null
        onDone()
    }

    // The service goes on to other episodes where there are no chapters
    val switchesEpisodes = session?.id is MediaId.Episode && chapters.size < 2
    val next = if (switchesEpisodes) PlaybackR.string.command_next_episode else CommonR.string.next_chapter
    val previous = if (switchesEpisodes) PlaybackR.string.command_previous_episode else CommonR.string.previous_chapter
    ListScreen(session?.session?.displayTitle.orEmpty()) { spec ->
        item { Row(spec, stringResource(next), icon = Icons.Default.SkipNext) { connection.nextChapter(); onDone() } }
        item { Row(spec, stringResource(previous), icon = Icons.Default.SkipPrevious) { connection.previousChapter(); onDone() } }
        if (chapters.size > 1) {
            item { Row(spec, stringResource(R.string.chapters), icon = Icons.AutoMirrored.Filled.List) { picker = Picker.Chapters } }
        }
        item {
            Row(
                spec,
                stringResource(CommonR.string.sleep_timer),
                sleepEndsAt?.let { stringResource(CommonR.string.sleep_remaining, formatTime((it - now).coerceAtLeast(0))) },
                Icons.Default.Bedtime,
            ) { picker = Picker.Sleep }
        }
        item { Row(spec, stringResource(CommonR.string.speed), "${connection.speed}x", Icons.Default.Speed) { picker = Picker.Speed } }
        if (book != null) {
            item {
                Row(spec, stringResource(CommonR.string.add_bookmark_here), formatTime(connection.positionMs), Icons.Default.BookmarkAdd) {
                    val positionMs = connection.positionMs
                    val name = chapters.getOrNull(chapterIndex)?.title?.takeIf { it.isNotBlank() } ?: formatTime(positionMs)
                    scope.launch {
                        catching { graph.repository.addBookmark(book.itemId, (positionMs / 1000).toDouble(), name) }
                            .onSuccess { onDone() }
                            .onFailure { Toast.makeText(context, PlaybackR.string.error_bookmark, Toast.LENGTH_LONG).show() }
                    }
                }
            }
            if (bookmarks.isNotEmpty()) {
                item {
                    Row(spec, stringResource(CommonR.string.bookmarks), bookmarks.size.toString(), Icons.Default.Bookmarks) { picker = Picker.Bookmarks }
                }
            }
        }
    }

    val dismiss = { picker = null }
    OptionsDialog(
        picker == Picker.Chapters,
        stringResource(R.string.chapters),
        chapters.mapIndexed { index, chapter ->
            val startMs = (chapter.start * 1000).toLong()
            Option(
                chapter.title.ifBlank { stringResource(CommonR.string.chapter_of, index + 1, chapters.size) },
                formatTime(startMs),
                selected = index == chapterIndex,
            ) { seekTo(startMs) }
        },
        dismiss,
    )
    OptionsDialog(
        picker == Picker.Speed,
        stringResource(CommonR.string.speed),
        PlayerCommands.SPEEDS.map { speed ->
            Option("${speed}x", selected = speed == connection.speed) {
                graph.settings.update { it.copy(speed = speed) }
                picker = null
            }
        },
        dismiss,
    )
    OptionsDialog(
        picker == Picker.Sleep,
        stringResource(CommonR.string.sleep_timer),
        listOf(0, 5, 10, 15, 30, 45, 60, 90).map { minutes ->
            val label = if (minutes == 0) stringResource(CommonR.string.sleep_off) else stringResource(CommonR.string.sleep_minutes, minutes)
            Option(label, selected = minutes == 0 && sleepEndsAt == null) {
                connection.setSleepTimer(minutes)
                picker = null
            }
        },
        dismiss,
    )
    OptionsDialog(
        picker == Picker.Bookmarks,
        stringResource(CommonR.string.bookmarks),
        bookmarks.map { bookmark ->
            val positionMs = (bookmark.time * 1000).toLong()
            Option(bookmark.title, formatTime(positionMs)) { seekTo(positionMs) }
        },
        dismiss,
    )
}
