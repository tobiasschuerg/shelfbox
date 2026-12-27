package com.tobiasschuerg.shelfbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tobiasschuerg.shelfbox.AccountActions
import com.tobiasschuerg.shelfbox.Watch
import com.tobiasschuerg.shelfbox.WatchConnection
import com.tobiasschuerg.shelfbox.WatchStatus
import com.tobiasschuerg.shelfbox.common.R
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.AutoDownloadWorker
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    // Saved, Android may stop the app while the browser is open for OpenID
    var watchLogin by rememberSaveable(stateSaver = WatchSaver) { mutableStateOf(null) }
    watchLogin?.let { watch ->
        WatchLoginScreen(watch, onClose = { watchLogin = null })
        return
    }
    val watches by produceState(emptyList<Watch>()) { value = WatchConnection(context).watches() }
    val graph = context.dataGraph
    val resources = LocalResources.current
    val settings by graph.settings.playback.collectAsStateWithLifecycle()
    val account by graph.accounts.account.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val seconds = { value: Int -> resources.getString(R.string.settings_seconds, value) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        ) {
            Section(stringResource(R.string.settings_playback))
            ChoiceRow(stringResource(R.string.settings_skip_back), listOf(5, 10, 15, 30), settings.skipBackSeconds, seconds) { value ->
                graph.settings.update { it.copy(skipBackSeconds = value) }
            }
            ChoiceRow(stringResource(R.string.settings_skip_forward), listOf(10, 15, 30, 60), settings.skipForwardSeconds, seconds) { value ->
                graph.settings.update { it.copy(skipForwardSeconds = value) }
            }
            ChoiceRow(
                stringResource(R.string.settings_sleep_default),
                listOf(15, 30, 45, 60),
                settings.sleepTimerMinutes,
                label = { resources.getString(R.string.sleep_minutes, it) },
            ) { value -> graph.settings.update { it.copy(sleepTimerMinutes = value) } }
            SwitchRow(stringResource(R.string.settings_smart_rewind), stringResource(R.string.settings_smart_rewind_summary), settings.smartRewind) { value ->
                graph.settings.update { it.copy(smartRewind = value) }
            }
            SwitchRow(stringResource(R.string.settings_autoplay), stringResource(R.string.settings_autoplay_summary), settings.autoplayNextEpisode) { value ->
                graph.settings.update { it.copy(autoplayNextEpisode = value) }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Section(stringResource(R.string.settings_library))
            SwitchRow(stringResource(R.string.settings_hide_finished), stringResource(R.string.settings_hide_finished_summary), settings.hideFinishedEpisodes) { value ->
                graph.settings.update { it.copy(hideFinishedEpisodes = value) }
            }
            SwitchRow(stringResource(R.string.settings_auto_download), stringResource(R.string.settings_auto_download_summary), settings.autoDownloadEpisodes) { value ->
                graph.settings.update { it.copy(autoDownloadEpisodes = value) }
                if (value) AutoDownloadWorker.runNow(context)
            }
            if (settings.autoDownloadEpisodes) {
                ChoiceRow(
                    stringResource(R.string.settings_auto_download_limit),
                    listOf(250, 500, 1000, 2000, 5000),
                    settings.autoDownloadLimitMb,
                    label = ::formatMegabytes,
                ) { value ->
                    graph.settings.update { it.copy(autoDownloadLimitMb = value) }
                    AutoDownloadWorker.runNow(context)
                }
            }
            SwitchRow(stringResource(R.string.settings_wifi_only), null, settings.downloadOnWifiOnly) { value ->
                graph.settings.update { it.copy(downloadOnWifiOnly = value) }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Section(stringResource(R.string.settings_account))
            account?.let {
                Text(
                    stringResource(R.string.settings_logged_in_as, it.username, it.serverUrl.toString()),
                    Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            OutlinedButton(
                onClick = { scope.launch { AccountActions(graph).logout() } },
                modifier = Modifier.padding(16.dp),
            ) { Text(stringResource(R.string.logout)) }
            if (watches.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Section(stringResource(R.string.settings_watch))
                watches.forEach { watch -> key(watch.nodeId) { WatchRow(watch, onLogin = { watchLogin = watch }) } }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            val privacyPolicyUrl = stringResource(R.string.privacy_policy_url)
            TextButton(
                // Without a browser there is nothing to open
                onClick = { runCatching { uriHandler.openUri(privacyPolicyUrl) } },
                modifier = Modifier.padding(horizontal = 4.dp),
            ) { Text(stringResource(R.string.privacy_policy)) }
        }
    }
}

private val WatchSaver = listSaver<Watch?, String>(
    save = { watch -> watch?.let { listOf(it.nodeId, it.name) }.orEmpty() },
    restore = { (nodeId, name) -> Watch(nodeId, name) },
)

/** Who is logged in on the watch, or the way to log in there. */
@Composable
private fun WatchRow(watch: Watch, onLogin: () -> Unit) {
    val context = LocalContext.current
    var asking by remember { mutableStateOf(true) }
    val status by produceState<WatchStatus?>(null) {
        value = WatchConnection(context).status(watch)
        asking = false
    }
    val username = status?.username
    Column(Modifier.padding(horizontal = 16.dp)) {
        if (username != null) {
            Text(watch.name, style = MaterialTheme.typography.bodyLarge)
            val details = listOfNotNull(
                stringResource(R.string.settings_logged_in_as, username, status?.serverUrl.orEmpty()),
                stringResource(R.string.downloads_storage, formatMegabytes(((status?.downloadedBytes ?: 0) / 1_000_000).toInt())),
                status?.appVersion?.let { stringResource(R.string.watch_version, it) },
            )
            details.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            Text(stringResource(R.string.watch_login_summary), style = MaterialTheme.typography.bodyMedium)
        }
        OutlinedButton(onClick = onLogin, enabled = !asking, modifier = Modifier.padding(vertical = 8.dp)) {
            Text(if (username != null) stringResource(R.string.watch_login_again) else stringResource(R.string.watch_login_on, watch.name))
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceRow(
    title: String,
    options: List<Int>,
    selected: Int,
    label: (Int) -> String,
    onSelect: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                FilterChip(selected = option == selected, onClick = { onSelect(option) }, label = { Text(label(option)) })
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, summary: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
