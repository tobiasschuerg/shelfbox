package com.tobiasschuerg.shelfbox.wear

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Dialog
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.LocalTextStyle
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight

/** A screen with a list that follows the round display, scrolls with the crown and shows a scroll bar. */
@Composable
fun ListScreen(
    title: String,
    state: TransformingLazyColumnState = rememberTransformingLazyColumnState(),
    content: TransformingLazyColumnScope.(TransformationSpec) -> Unit,
) {
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding, modifier = Modifier.fillMaxSize()) {
            item {
                ListHeader(Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                    Text(title, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            content(spec)
        }
    }
}

@Composable
fun TransformingLazyColumnItemScope.Row(
    spec: TransformationSpec,
    label: String,
    detail: String? = null,
    icon: ImageVector? = null,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
        transformation = SurfaceTransformation(spec),
        colors = if (highlighted) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
        icon = icon?.let { { Icon(it, null) } },
        secondaryLabel = detail?.let { { Text(it, textAlign = TextAlign.Start, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
        // Long German words don't fit on small watches
        label = {
            Text(
                label,
                style = LocalTextStyle.current.copy(hyphens = Hyphens.Auto),
                textAlign = TextAlign.Start,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

@Composable
fun TransformingLazyColumnItemScope.Note(spec: TransformationSpec, text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text,
        Modifier.fillMaxWidth().transformedHeight(this, spec),
        color = color,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
}

class Option(val label: String, val detail: String? = null, val selected: Boolean = false, val onClick: () -> Unit)

/** A list to pick from, in front of the screen. Swiping closes it. */
@Composable
fun OptionsDialog(visible: Boolean, title: String, options: List<Option>, onDismiss: () -> Unit) {
    Dialog(visible = visible, onDismissRequest = onDismiss) {
        ListScreen(title) { spec ->
            items(options.size) { index ->
                val option = options[index]
                Row(spec, option.label, option.detail, icon = if (option.selected) Icons.Default.Check else null, onClick = option.onClick)
            }
        }
    }
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}
