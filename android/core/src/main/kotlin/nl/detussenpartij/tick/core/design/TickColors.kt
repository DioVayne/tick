package nl.detussenpartij.tick.core.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Tick's colours: the CSS variables at the top of public/style.css, under the same names (`--accent-text` is
 * [accentText]). Keep the two in step when a colour changes.
 */
@Immutable
data class TickColors(
    /** The page. */
    val bg: Color,
    /** Cards, inputs and panels on the page. */
    val card: Color,
    /** Quiet filled areas. */
    val fill: Color,
    val text: Color,
    /** Secondary text; reaches AA contrast on [side], [fill] and [sel]. */
    val muted: Color,
    /** Hairlines and borders. */
    val line: Color,
    val accent: Color,
    /** Text and icons on [accent]. */
    val accentText: Color,
    /** Overdue, delete. */
    val danger: Color,
    /** Reminders and hints. */
    val bell: Color,
    val ok: Color,
    /** Links and the current item in the navigation. */
    val link: Color,
    val toastBg: Color,
    /** The veil behind a sheet or dialog (already transparent). */
    val scrim: Color,
    /** The sidebar; in the dark also the bottom bar. */
    val side: Color,
    /** A row under the pointer or with focus. */
    val hover: Color,
    /** The selected row. */
    val sel: Color,
    val shadow: Color,
    /** Search hits. */
    val mark: Color,
    /** Tidy up. */
    val manager: Color,
    val managerText: Color,
    val isDark: Boolean,
)

/**
 * A colour theme: one set for light and one for dark, like a `data-palette` block in style.css. Which of the two is
 * used is a separate choice ([ThemeMode]).
 */
@Immutable
class TickPalette(val id: String, val light: TickColors, val dark: TickColors) {
    fun colors(dark: Boolean): TickColors = if (dark) this.dark else light
}

/** The palettes the app knows. A new one (Retro, `data-palette="retro"` in style.css) is one more entry in [all]. */
object TickPalettes {
    val Standard = TickPalette(
        id = "standard",
        light = TickColors(
            bg = Color(0xFFFFFFFF), card = Color(0xFFFFFFFF), fill = Color(0xFFF3F3F3), text = Color(0xFF191919),
            muted = Color(0xFF686868), line = Color(0xFFECECEC),
            accent = Color(0xFF3D6CF2), accentText = Color(0xFFFFFFFF), danger = Color(0xFFD1242F), bell = Color(0xFFB45309),
            ok = Color(0xFF1A7F37), link = Color(0xFF3D6CF2), toastBg = Color(0xFFD1242F), scrim = Color(0x59000000),
            side = Color(0xFFF7F7F7), hover = Color(0xFFF2F2F2), sel = Color(0xFFEBEBEB), shadow = Color(0x26000000),
            mark = Color(0xFFFDE68A), manager = Color(0xFFF4A259), managerText = Color(0xFF3A1D00),
            isDark = false,
        ),
        dark = TickColors(
            bg = Color(0xFF1E1E1E), card = Color(0xFF282828), fill = Color(0xFF2A2A2A), text = Color(0xFFE6E6E6),
            muted = Color(0xFF959595), line = Color(0xFF2E2E2E),
            accent = Color(0xFF4772FA), accentText = Color(0xFFFFFFFF), danger = Color(0xFFF85149), bell = Color(0xFFFBBF24),
            ok = Color(0xFF3FB950), link = Color(0xFF6D90FB), toastBg = Color(0xFFD1242F), scrim = Color(0x80000000),
            side = Color(0xFF191919), hover = Color(0xFF262626), sel = Color(0xFF2E2E2E), shadow = Color(0x8C000000),
            mark = Color(0xFF854D0E), manager = Color(0xFFE8964A), managerText = Color(0xFF2A1400),
            isDark = true,
        ),
    )

    val all: List<TickPalette> = listOf(Standard)

    /** The palette with this id, or [Standard] for a name this version does not know. */
    fun byId(id: String?): TickPalette = all.firstOrNull { it.id == id } ?: Standard
}

/** Light, dark, or whatever the phone says (`data-theme` in the PWA). */
enum class ThemeMode { Auto, Light, Dark }
