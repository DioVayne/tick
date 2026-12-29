package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Tick's colours: the CSS variables at the top of public/style.css, under the same names (`--accent-text` is
 * [accentText]). Keep the two in step when a colour changes. Only [warning] and the three of the small menu are the app's own.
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
    /**
     * The surface of what must not be overlooked, everywhere it is said ([WarningCard], [WarningGroup], the line on
     * Today): a card with [bell] in it. Retro has much more of it: its page is that yellowish brown itself.
     */
    val warning: Color,
    /** A small menu over the screen ([TickMenu]). The web app has no menu on a row. */
    val menu: Color,
    /** The line around that menu and around the task it belongs to: 3 to 1 or more against what is behind it. */
    val menuLine: Color,
    /** Delete, in that menu. */
    val menuDanger: Color,
    val isDark: Boolean,
)

/**
 * A colour theme: one set for light and one for dark, like a `data-palette` block in style.css. Which of the two is
 * used is a separate choice ([ThemeMode]).
 */
@Immutable
class TickPalette(val id: String, val light: TickColors, val dark: TickColors, val shapes: TickShapes = TickShapes()) {
    fun colors(dark: Boolean): TickColors = if (dark) this.dark else light
}

/** The palettes the app knows, as the `data-palette` blocks of style.css. A new one is one more entry in [all]. */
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
            warning = Color(0xFFF5E9DF), menu = Color(0xFFECF0FE), menuLine = Color(0xFF3D6CF2), menuDanger = Color(0xFFD1242F),
            isDark = false,
        ),
        dark = TickColors(
            bg = Color(0xFF1E1E1E), card = Color(0xFF282828), fill = Color(0xFF2A2A2A), text = Color(0xFFE6E6E6),
            muted = Color(0xFF959595), line = Color(0xFF2E2E2E),
            accent = Color(0xFF4772FA), accentText = Color(0xFFFFFFFF), danger = Color(0xFFF85149), bell = Color(0xFFFBBF24),
            ok = Color(0xFF3FB950), link = Color(0xFF6D90FB), toastBg = Color(0xFFD1242F), scrim = Color(0x80000000),
            side = Color(0xFF191919), hover = Color(0xFF262626), sel = Color(0xFF2E2E2E), shadow = Color(0x8C000000),
            mark = Color(0xFF854D0E), manager = Color(0xFFE8964A), managerText = Color(0xFF2A1400),
            warning = Color(0xFF524627), menu = Color(0xFF2E354E), menuLine = Color(0xFF6D90FB), menuDanger = Color(0xFFFF8A80),
            isDark = true,
        ),
    )

    /**
     * "Retro 70s": warm paper, brown ink and orange (`[data-palette="retro"]` in style.css), with rounder corners and
     * a round tick box, as the web app draws them there.
     */
    val Retro = TickPalette(
        id = "retro",
        light = TickColors(
            bg = Color(0xFFFBEFD0), card = Color(0xFFFFF6DC), fill = Color(0xFFF2DCA0), text = Color(0xFF3A1F0D),
            muted = Color(0xFF6E4524), line = Color(0xFFD9B878),
            accent = Color(0xFFFF8C00), accentText = Color(0xFF2E1608), danger = Color(0xFFB3261E), bell = Color(0xFF8F5200),
            ok = Color(0xFF35711B), link = Color(0xFFA0522D), toastBg = Color(0xFFB3261E), scrim = Color(0x663A1F0D),
            side = Color(0xFFF0D48F), hover = Color(0xFFF5DFA6), sel = Color(0xFFE6C470), shadow = Color(0x383A1F0D),
            mark = Color(0xFFF6C744), manager = Color(0xFFCD853F), managerText = Color(0xFF2A1400),
            warning = Color(0xFFD2B484), menu = Color(0xFFFFFAEC), menuLine = Color(0xFFA0522D), menuDanger = Color(0xFFB3261E),
            isDark = false,
        ),
        dark = TickColors(
            bg = Color(0xFF2A1708), card = Color(0xFF38200F), fill = Color(0xFF46290F), text = Color(0xFFF6E3B4),
            muted = Color(0xFFD2A56A), line = Color(0xFF5A3A1C),
            accent = Color(0xFFFF8C00), accentText = Color(0xFF2A1708), danger = Color(0xFFFF8A7A), bell = Color(0xFFFBBF24),
            ok = Color(0xFF9BCF74), link = Color(0xFFE8A35C), toastBg = Color(0xFFB3261E), scrim = Color(0x8C000000),
            side = Color(0xFF211106), hover = Color(0xFF3F2610), sel = Color(0xFF563418), shadow = Color(0x99000000),
            mark = Color(0xFF8A5A00), manager = Color(0xFFCD853F), managerText = Color(0xFF2A1400),
            warning = Color(0xFF725015), menu = Color(0xFF5C330C), menuLine = Color(0xFFE8A35C), menuDanger = Color(0xFFFF8A7A),
            isDark = true,
        ),
        shapes = TickShapes(
            check = RoundedCornerShape(percent = 50),
            control = RoundedCornerShape(18.dp),
            card = RoundedCornerShape(18.dp),
            checkBorder = 2.dp,
        ),
    )

    val all: List<TickPalette> = listOf(Standard, Retro)

    /** The palette with this id, or [Standard] for a name this version does not know. */
    fun byId(id: String?): TickPalette = all.firstOrNull { it.id == id } ?: Standard

    /** The palette these colours come from (what a page of the Tick inside the app has to take over). */
    fun of(colors: TickColors): TickPalette = all.firstOrNull { it.light === colors || it.dark === colors } ?: Standard
}

/** Light, dark, or whatever the phone says (`data-theme` in the PWA). */
enum class ThemeMode { Auto, Light, Dark }

/** [a] with [part] (0..1) of [b] in it, as `color-mix(in srgb, …)` in style.css mixes (Compose's `lerp` takes another road). */
fun mix(a: Color, b: Color, part: Float): Color =
    Color(a.red + (b.red - a.red) * part, a.green + (b.green - a.green) * part, a.blue + (b.blue - a.blue) * part, a.alpha + (b.alpha - a.alpha) * part)
