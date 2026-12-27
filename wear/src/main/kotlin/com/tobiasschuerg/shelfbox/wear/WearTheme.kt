package com.tobiasschuerg.shelfbox.wear

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import com.tobiasschuerg.shelfbox.ui.DarkColors

/** [DarkColors] on black, which saves power and hides the edge of the display. */
private val WearColors = with(DarkColors) {
    ColorScheme(
        primary = primary,
        primaryDim = primary,
        primaryContainer = primaryContainer,
        onPrimary = onPrimary,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        secondaryDim = secondary,
        secondaryContainer = secondaryContainer,
        onSecondary = onSecondary,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        tertiaryDim = tertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiary = onTertiary,
        onTertiaryContainer = onTertiaryContainer,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        onSurface = onSurface,
        onSurfaceVariant = onSurfaceVariant,
        outline = outline,
        outlineVariant = outlineVariant,
        background = Color.Black,
        onBackground = onBackground,
        error = error,
        errorDim = error,
        errorContainer = errorContainer,
        onError = onError,
        onErrorContainer = onErrorContainer,
    )
}

@Composable
fun WearTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = WearColors, content = content)
