package com.tobiasschuerg.shelfbox.tv

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import com.tobiasschuerg.shelfbox.AccountActions
import com.tobiasschuerg.shelfbox.common.R
import com.tobiasschuerg.shelfbox.data.dataGraph
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(onRefresh: () -> Unit) {
    val graph = LocalContext.current.dataGraph
    val settings by graph.settings.playback.collectAsStateWithLifecycle()
    val account by graph.accounts.account.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = SAFE_HORIZONTAL, bottom = SAFE_VERTICAL),
    ) {
        item { Section(stringResource(R.string.settings_playback)) }
        item {
            SecondsRow(stringResource(R.string.settings_skip_back), listOf(5, 10, 15, 30), settings.skipBackSeconds, Modifier.focusRequester(first)) { value ->
                graph.settings.update { it.copy(skipBackSeconds = value) }
            }
        }
        item {
            SecondsRow(stringResource(R.string.settings_skip_forward), listOf(10, 15, 30, 60), settings.skipForwardSeconds) { value ->
                graph.settings.update { it.copy(skipForwardSeconds = value) }
            }
        }
        item {
            SwitchRow(stringResource(R.string.settings_smart_rewind), stringResource(R.string.settings_smart_rewind_summary), settings.smartRewind) { value ->
                graph.settings.update { it.copy(smartRewind = value) }
            }
        }
        item {
            SwitchRow(stringResource(R.string.settings_autoplay), stringResource(R.string.settings_autoplay_summary), settings.autoplayNextEpisode) { value ->
                graph.settings.update { it.copy(autoplayNextEpisode = value) }
            }
        }
        item { Section(stringResource(R.string.settings_library)) }
        item {
            SwitchRow(stringResource(R.string.settings_hide_finished), stringResource(R.string.settings_hide_finished_summary), settings.hideFinishedEpisodes) { value ->
                graph.settings.update { it.copy(hideFinishedEpisodes = value) }
            }
        }
        item {
            Row(stringResource(R.string.refresh)) {
                scope.launch {
                    graph.repository.expireCache()
                    onRefresh()
                }
            }
        }
        item { Section(stringResource(R.string.settings_account)) }
        item {
            Row(
                stringResource(R.string.logout),
                account?.let { stringResource(R.string.settings_logged_in_as, it.username, it.serverUrl.toString()) },
            ) { scope.launch { AccountActions(graph).logout() } }
        }
        item {
            // TVs rarely have a browser, so the address is there to read
            Text(
                stringResource(R.string.privacy_policy) + ": " + stringResource(R.string.privacy_policy_url),
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun Row(title: String, summary: String? = null, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    ListItem(
        selected = false,
        scale = ListItemDefaults.scale(focusedScale = 1f),
        onClick = onClick,
        modifier = modifier,
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = trailing,
    )
}

@Composable
private fun SecondsRow(title: String, options: List<Int>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(title, modifier = modifier, trailing = { Text(stringResource(R.string.settings_seconds, selected)) }) { open = true }
    if (open) {
        OptionsDialog(
            title,
            options.map { value ->
                Option(stringResource(R.string.settings_seconds, value), selected = value == selected) {
                    open = false
                    onSelect(value)
                }
            },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun SwitchRow(title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(title, summary, trailing = { Switch(checked, onCheckedChange = null) }) { onChange(!checked) }
}
