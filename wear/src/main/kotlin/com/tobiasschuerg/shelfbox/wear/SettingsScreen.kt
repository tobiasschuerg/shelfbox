package com.tobiasschuerg.shelfbox.wear

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import com.tobiasschuerg.shelfbox.AccountActions
import com.tobiasschuerg.shelfbox.common.R
import com.tobiasschuerg.shelfbox.data.ProgressKey
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.PlaybackGraph
import com.tobiasschuerg.shelfbox.ui.formatMegabytes
import kotlinx.coroutines.launch

private enum class Seconds { Back, Forward }

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val graph = context.dataGraph
    val playback = PlaybackGraph.get(context)
    val settings by graph.settings.playback.collectAsStateWithLifecycle()
    val account by graph.accounts.account.collectAsStateWithLifecycle()
    val states by playback.downloads.states.collectAsStateWithLifecycle()
    val progress by graph.repository.progress.collectAsStateWithLifecycle()
    val bytes = remember(states) { playback.downloadedBytes }
    val played = states.keys.filter { progress[ProgressKey(it.itemId, it.episodeId)]?.isFinished == true }
    var picker by remember { mutableStateOf<Seconds?>(null) }

    ListScreen(stringResource(R.string.settings)) { spec ->
        item {
            Row(spec, stringResource(R.string.settings_skip_back), stringResource(R.string.settings_seconds, settings.skipBackSeconds)) { picker = Seconds.Back }
        }
        item {
            Row(spec, stringResource(R.string.settings_skip_forward), stringResource(R.string.settings_seconds, settings.skipForwardSeconds)) {
                picker = Seconds.Forward
            }
        }
        item {
            SwitchRow(spec, stringResource(R.string.settings_smart_rewind), settings.smartRewind) { value ->
                graph.settings.update { it.copy(smartRewind = value) }
            }
        }
        item {
            SwitchRow(spec, stringResource(R.string.settings_autoplay), settings.autoplayNextEpisode) { value ->
                graph.settings.update { it.copy(autoplayNextEpisode = value) }
            }
        }
        item {
            SwitchRow(spec, stringResource(R.string.settings_hide_finished), settings.hideFinishedEpisodes) { value ->
                graph.settings.update { it.copy(hideFinishedEpisodes = value) }
            }
        }
        item { Row(spec, stringResource(R.string.refresh)) { graph.scope.launch { graph.repository.expireCache() } } }
        item { Note(spec, stringResource(R.string.downloads_storage, formatMegabytes((bytes / 1_000_000).toInt()))) }
        if (played.isNotEmpty()) {
            item {
                Row(spec, stringResource(R.string.downloads_delete_played, played.size)) {
                    graph.scope.launch { played.forEach { playback.downloads.remove(it) } }
                }
            }
        }
        item {
            Row(
                spec,
                stringResource(R.string.logout),
                account?.let { stringResource(R.string.settings_logged_in_as, it.username, it.serverUrl.host) },
            ) { graph.scope.launch { AccountActions(graph).logout() } }
        }
        item { Note(spec, stringResource(R.string.privacy_policy) + ": " + stringResource(R.string.privacy_policy_url)) }
    }

    OptionsDialog(
        picker == Seconds.Back,
        stringResource(R.string.settings_skip_back),
        secondsOptions(listOf(5, 10, 15, 30), settings.skipBackSeconds) { value ->
            graph.settings.update { it.copy(skipBackSeconds = value) }
            picker = null
        },
        onDismiss = { picker = null },
    )
    OptionsDialog(
        picker == Seconds.Forward,
        stringResource(R.string.settings_skip_forward),
        secondsOptions(listOf(10, 15, 30, 60), settings.skipForwardSeconds) { value ->
            graph.settings.update { it.copy(skipForwardSeconds = value) }
            picker = null
        },
        onDismiss = { picker = null },
    )
}

@Composable
private fun secondsOptions(values: List<Int>, selected: Int, onSelect: (Int) -> Unit) = values.map { value ->
    Option(stringResource(R.string.settings_seconds, value), selected = value == selected) { onSelect(value) }
}

@Composable
private fun TransformingLazyColumnItemScope.SwitchRow(spec: TransformationSpec, title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    SwitchButton(
        checked = checked,
        onCheckedChange = onChange,
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
        transformation = SurfaceTransformation(spec),
        label = { Text(title) },
    )
}
