package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight

/**
 * Tick's look for everything inside [content]: colours, text styles, spacing and shapes mirrored from
 * public/style.css. Screens read them through [TickTheme] (`TickTheme.colors.muted`, `TickTheme.type.row`,
 * `TickTheme.spacing.rowPad`); stock Material 3 components get a matching [MaterialTheme].
 *
 * Text size and spacing are parameters because they are settings: change the argument and every screen follows.
 *
 * @param mode light, dark or follow the phone.
 * @param palette the colour theme; [TickPalettes.Standard] until more exist.
 */
@Composable
fun TickTheme(
    mode: ThemeMode = ThemeMode.Auto,
    palette: TickPalette = TickPalettes.Standard,
    textSize: TextSize = TextSize.M,
    density: RowDensity = RowDensity.Normal,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.Auto -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val colors = palette.colors(dark)
    val type = remember(textSize) { TickTypography(textSize) }
    val spacing = remember(density) { TickSpacing(density) }
    val shapes = remember { TickShapes() }
    CompositionLocalProvider(
        LocalTickColors provides colors,
        LocalTickTypography provides type,
        LocalTickSpacing provides spacing,
        LocalTickShapes provides shapes,
    ) {
        MaterialTheme(
            colorScheme = remember(colors) { materialColors(colors) },
            typography = remember(type) { materialTypography(type) },
            shapes = remember(shapes) { materialShapes(shapes) },
            content = content,
        )
    }
}

/** The current Tick look, inside [TickTheme]. */
object TickTheme {
    val colors: TickColors
        @Composable @ReadOnlyComposable get() = LocalTickColors.current
    val type: TickTypography
        @Composable @ReadOnlyComposable get() = LocalTickTypography.current
    val spacing: TickSpacing
        @Composable @ReadOnlyComposable get() = LocalTickSpacing.current
    val shapes: TickShapes
        @Composable @ReadOnlyComposable get() = LocalTickShapes.current
}

val LocalTickColors = staticCompositionLocalOf { TickPalettes.Standard.light }
val LocalTickTypography = staticCompositionLocalOf { TickTypography() }
val LocalTickSpacing = staticCompositionLocalOf { TickSpacing() }
val LocalTickShapes = staticCompositionLocalOf { TickShapes() }

/** Tick's colours in Material 3's roles, so buttons, bars, sheets and dialogs from the library fit in. */
internal fun materialColors(c: TickColors): ColorScheme {
    val base = if (c.isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = c.accent, onPrimary = c.accentText,
        primaryContainer = c.sel, onPrimaryContainer = c.text,
        inversePrimary = c.link,
        secondary = c.accent, onSecondary = c.accentText,
        secondaryContainer = c.sel, onSecondaryContainer = c.text,
        tertiary = c.bell, onTertiary = c.bg,
        tertiaryContainer = c.fill, onTertiaryContainer = c.text,
        background = c.bg, onBackground = c.text,
        surface = c.bg, onSurface = c.text,
        surfaceVariant = c.fill, onSurfaceVariant = c.muted,
        // No tinting of raised surfaces: Tick separates surfaces with its own greys.
        surfaceTint = Color.Transparent,
        inverseSurface = c.text, inverseOnSurface = c.bg,
        error = c.danger, onError = Color.White,
        errorContainer = c.fill, onErrorContainer = c.danger,
        outline = c.muted, outlineVariant = c.line,
        scrim = Color.Black,
        surfaceBright = c.card, surfaceDim = c.side,
        surfaceContainerLowest = c.bg, surfaceContainerLow = c.card, surfaceContainer = c.card,
        surfaceContainerHigh = c.fill, surfaceContainerHighest = c.sel,
    )
}

internal fun materialTypography(t: TickTypography): Typography {
    val semi = FontWeight.SemiBold
    return Typography(
        displayLarge = t.title, displayMedium = t.title, displaySmall = t.title,
        headlineLarge = t.title, headlineMedium = t.title, headlineSmall = t.heading,
        titleLarge = t.title, titleMedium = t.heading, titleSmall = t.label.copy(fontWeight = semi),
        bodyLarge = t.body, bodyMedium = t.row, bodySmall = t.meta,
        labelLarge = t.label.copy(fontWeight = semi), labelMedium = t.small, labelSmall = t.tiny,
    )
}

internal fun materialShapes(s: TickShapes): Shapes =
    Shapes(extraSmall = s.check, small = s.small, medium = s.control, large = s.card, extraLarge = s.sheet)
