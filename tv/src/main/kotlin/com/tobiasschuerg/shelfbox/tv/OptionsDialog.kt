package com.tobiasschuerg.shelfbox.tv

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text

class Option(
    val label: String,
    val detail: String? = null,
    val selected: Boolean = false,
    val onLongClick: (() -> Unit)? = null,
    val onClick: () -> Unit,
)

/** A list to pick from, in front of the screen. The focus starts at the selected option. */
@Composable
fun OptionsDialog(title: String, options: List<Option>, onDismiss: () -> Unit, hint: String? = null) {
    Dialog(onDismissRequest = onDismiss) {
        // The key that opened the dialog with a long press is still down, letting it go is not a click in here
        var ready by remember { mutableStateOf(false) }
        val start = remember { options.indexOfFirst { it.selected }.coerceAtLeast(0) }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        Surface(
            Modifier.width(420.dp).onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) ready = true
                !ready
            },
            shape = RoundedCornerShape(16.dp),
            colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(title, Modifier.padding(8.dp), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                hint?.let { Text(it, Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall) }
                LazyColumn(Modifier.padding(top = 8.dp), state = rememberLazyListState(initialFirstVisibleItemIndex = (start - 2).coerceAtLeast(0))) {
                    itemsIndexed(options) { index, option ->
                        ListItem(
                            selected = false,
                            scale = ListItemDefaults.scale(focusedScale = 1f),
                            onClick = option.onClick,
                            onLongClick = option.onLongClick,
                            modifier = if (index == start) Modifier.focusRequester(focus) else Modifier,
                            headlineContent = { Text(option.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = option.detail?.let { { Text(it) } },
                            trailingContent = if (option.selected) ({ Icon(Icons.Default.Check, null) }) else null,
                        )
                    }
                }
            }
        }
    }
}
