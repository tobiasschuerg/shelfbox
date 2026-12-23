package com.tobiasschuerg.shelfbox.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {

    @Test
    fun `text is readable in the light theme`() = assertReadable(LightColors)

    @Test
    fun `text is readable in the dark theme`() = assertReadable(DarkColors)

    /** WCAG AA asks for 4.5:1. */
    private fun assertReadable(colors: ColorScheme) = with(colors) {
        val surfaces = listOf(
            surface, surfaceContainerLowest, surfaceContainerLow, surfaceContainer, surfaceContainerHigh, surfaceContainerHighest,
        )
        val onSurfaces = listOf(onSurface, onSurfaceVariant, primary, tertiary, error)
        val pairs = surfaces.flatMap { background -> onSurfaces.map { it to background } } + listOf(
            onBackground to background,
            onPrimary to primary,
            onPrimaryContainer to primaryContainer,
            onSecondary to secondary,
            onSecondaryContainer to secondaryContainer,
            onTertiary to tertiary,
            onTertiaryContainer to tertiaryContainer,
            onError to error,
            onErrorContainer to errorContainer,
            onSurfaceVariant to surfaceVariant,
            inverseOnSurface to inverseSurface,
            inversePrimary to inverseSurface,
        )
        val unreadable = pairs.filter { (text, background) -> contrast(text, background) < 4.5f }
        assertTrue(unreadable.joinToString("\n") { (a, b) -> "$a on $b: ${contrast(a, b)}" }, unreadable.isEmpty())
    }

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }
}
