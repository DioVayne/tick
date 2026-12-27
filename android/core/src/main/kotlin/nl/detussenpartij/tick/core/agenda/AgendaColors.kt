package nl.detussenpartij.tick.core.agenda

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import nl.detussenpartij.tick.core.design.TickColors
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.logic.CalendarSource

/** `color-mix(in srgb, a share, b)` of style.css: plain numbers per channel. (Compose's own `lerp` mixes in another space.) */
internal fun mix(a: Color, share: Float, b: Color): Color =
    Color(a.red * share + b.red * (1 - share), a.green * share + b.green * (1 - share), a.blue * share + b.blue * (1 - share))

/** The colours of calendars, shared by the Calendar and the week grid (`.src-0` … in public/style.css). */
object SourceColors {
    /** The fixed colours; the first is the app's own accent colour. */
    private val FIXED = longArrayOf(0, 0xFF2F9E44, 0xFFAE3EC9, 0xFFE8590C, 0xFF0C8599, 0xFFE64980, 0xFFC08A00, 0xFF5C7CFA)

    /** The colour of a calendar: one of the fixed ones, or the person's own; [accent] for the first, [plain] with one calendar. */
    fun of(source: CalendarSource?, accent: Color, plain: Color): Color {
        if (source == null) return plain
        source.hex?.let { hex -> hex.drop(1).toLongOrNull(16)?.let { return Color(0xFF000000 or it) } }
        val n = source.number ?: return plain
        return if (n <= 0 || n >= FIXED.size) accent else Color(FIXED[n])
    }
}

/** The colours of the week grid: the `--ag-*` variables of public/style.css and what `.apick-*` mixes of them. */
@Immutable
class AgendaColors internal constructor(private val c: TickColors) {
    private val warm = TickPalettes.of(c) === TickPalettes.Retro
    private fun pick(light: Long, dark: Long, retro: Color): Color = if (warm) retro else Color(if (c.isDark) dark else light)

    val bg = pick(0xFFFFFFFF, 0xFF181C22, c.card)
    val tile = pick(0xFFF2F4F7, 0xFF20252D, c.fill)
    val pill = pick(0xFFE3E7EC, 0xFF0E1014, c.line)
    val ink = pick(0xFF1B1F24, 0xFFE6E8EB, c.text)
    val muted = pick(0xFF6B7280, 0xFF8B93A1, c.muted)
    val tip = pick(0xFFB45309, 0xFFFBBF24, c.bell)
    val now = pick(0xFFD1242F, 0xFFFF7B72, c.danger)
    val accent = c.accent
    val accentText = c.accentText
    val link = c.link

    val weekend = mix(tile, 0.5f, bg)
    val weekendName = mix(accent, 0.55f, muted)
    val past = mix(tile, 0.8f, bg)
    val freeLine = mix(accent, 0.08f, pill)
    val freeFill = mix(accent, 0.02f, bg)
    val freeText = mix(link, 0.4f, muted)
    val nightLine = mix(accent, 0.06f, pill)
    val nightText = mix(link, 0.25f, muted)
    val tipLine = mix(tip, 0.6f, bg)
    val tipFill = mix(tip, 0.16f, bg)
    val tipText = mix(tip, 0.75f, ink)
    val stripe = mix(muted, 0.55f, bg)
    val moreLine = mix(accent, 0.35f, pill)
    val button = mix(accent, 0.1f, bg)

    /** The line at the side of an appointment. */
    fun side(source: CalendarSource?): Color = SourceColors.of(source, accent, stripe)

    /** The area of an appointment. */
    fun area(source: CalendarSource?): Color = if (source == null) pill else mix(SourceColors.of(source, accent, pill), 0.1f, pill)

    /** An appointment for information only: its colour, of which the stripes are a shade. */
    fun info(source: CalendarSource?): Color = SourceColors.of(source, accent, muted)
}

@Composable
fun agendaColors(): AgendaColors {
    val colors = TickTheme.colors
    return remember(colors) { AgendaColors(colors) }
}
