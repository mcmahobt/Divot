package io.github.mcmahobt.golfswing.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import io.github.mcmahobt.golfswing.ui.review.Pal

/** One dark look for the whole app, from the swing review design. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = Pal.accent, onPrimary = Pal.onAccent,
        primaryContainer = Color(0xFF2C3A1D), onPrimaryContainer = Pal.text,
        secondary = Pal.green, onSecondary = Color(0xFF07130C),
        secondaryContainer = Color(0xFF243024), onSecondaryContainer = Pal.text,
        tertiary = Pal.plane,
        background = Pal.bg, onBackground = Pal.text,
        surface = Pal.bg, onSurface = Pal.text,
        surfaceVariant = Pal.panel, onSurfaceVariant = Pal.muted,
        surfaceContainerLowest = Pal.bg, surfaceContainerLow = Pal.panel, surfaceContainer = Pal.panel,
        surfaceContainerHigh = Pal.panel2, surfaceContainerHighest = Pal.panel2,
        outline = Color(0x33FFFFFF), outlineVariant = Pal.line,
        error = Pal.red,
    )
    MaterialTheme(colorScheme = colors, content = content)
}
