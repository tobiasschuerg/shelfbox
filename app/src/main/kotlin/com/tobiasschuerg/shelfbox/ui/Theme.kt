package com.tobiasschuerg.shelfbox.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * The red, yellow and cream of the launcher icon. The red is darker than in the icon, so white text on it is readable.
 * Errors are crimson to tell them from the primary color. The backgrounds are also in colors.xml, for the launch window.
 */
internal val LightColors = lightColorScheme(
    primary = Color(0xFFB4371E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDAD1),
    onPrimaryContainer = Color(0xFF5F1404),
    inversePrimary = Color(0xFFFFB4A2),
    secondary = Color(0xFF77574F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFDDD2),
    onSecondaryContainer = Color(0xFF2C1510),
    tertiary = Color(0xFF7A5900),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDF9E),
    onTertiaryContainer = Color(0xFF261A00),
    error = Color(0xFFB3003C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFD9DF),
    onErrorContainer = Color(0xFF3F0011),
    background = Color(0xFFFFF8F0),
    onBackground = Color(0xFF231917),
    surface = Color(0xFFFFF8F0),
    onSurface = Color(0xFF231917),
    surfaceVariant = Color(0xFFF5DED8),
    onSurfaceVariant = Color(0xFF53433F),
    surfaceTint = Color(0xFFB4371E),
    inverseSurface = Color(0xFF392E2B),
    inverseOnSurface = Color(0xFFFFEDE8),
    outline = Color(0xFF85736E),
    outlineVariant = Color(0xFFD8C2BC),
    surfaceBright = Color(0xFFFFF8F0),
    surfaceDim = Color(0xFFE8D7CE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFF2E8),
    surfaceContainer = Color(0xFFFBECE1),
    surfaceContainerHigh = Color(0xFFF5E6DB),
    surfaceContainerHighest = Color(0xFFF0E0D5),
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFFFFB4A2),
    onPrimary = Color(0xFF5F1404),
    primaryContainer = Color(0xFF8F2A12),
    onPrimaryContainer = Color(0xFFFFDAD1),
    inversePrimary = Color(0xFFB4371E),
    secondary = Color(0xFFE7BDB2),
    onSecondary = Color(0xFF442A23),
    secondaryContainer = Color(0xFF5D3F37),
    onSecondaryContainer = Color(0xFFFFDAD1),
    tertiary = Color(0xFFFFD166),
    onTertiary = Color(0xFF3F2E00),
    tertiaryContainer = Color(0xFF5B4300),
    onTertiaryContainer = Color(0xFFFFDF9E),
    error = Color(0xFFFFB1C1),
    onError = Color(0xFF5F0021),
    errorContainer = Color(0xFF8E0034),
    onErrorContainer = Color(0xFFFFD9DF),
    background = Color(0xFF1A1210),
    onBackground = Color(0xFFF1DFDA),
    surface = Color(0xFF1A1210),
    onSurface = Color(0xFFF1DFDA),
    surfaceVariant = Color(0xFF53433F),
    onSurfaceVariant = Color(0xFFD8C2BC),
    surfaceTint = Color(0xFFFFB4A2),
    inverseSurface = Color(0xFFF1DFDA),
    inverseOnSurface = Color(0xFF392E2B),
    outline = Color(0xFFA08C87),
    outlineVariant = Color(0xFF53433F),
    surfaceBright = Color(0xFF423733),
    surfaceDim = Color(0xFF1A1210),
    surfaceContainerLowest = Color(0xFF140C0A),
    surfaceContainerLow = Color(0xFF221A17),
    surfaceContainer = Color(0xFF271E1B),
    surfaceContainerHigh = Color(0xFF322825),
    surfaceContainerHighest = Color(0xFF3D322F),
)

@Composable
fun ShelfTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}
