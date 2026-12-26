package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * The text size setting (`data-font` in style.css: the size of 1rem in px). Every text style is a number of rem, so
 * the whole app scales with it; the phone's own font scale still applies on top (sizes are sp).
 */
enum class TextSize(val rem: Float) { S(14f), M(16f), L(18f), XL(20f) }

/** The spacing setting (`data-density` in style.css: `--row-pad`, the padding above and below a task row). */
enum class RowDensity(val rowPad: Dp) { Compact(0.dp), Normal(2.dp), Roomy(8.dp) }

/**
 * Tick's text styles, by what they are for. The sizes are the rem values style.css uses, times the text size setting.
 */
@Immutable
class TickTypography(private val size: TextSize = TextSize.M) {
    private fun style(rem: Float, weight: FontWeight = FontWeight.Normal, lineHeight: Float = 1.4f) =
        TextStyle(fontSize = (rem * size.rem).sp, fontWeight = weight, lineHeight = lineHeight.em)

    /** Screen title (h1, 1.25rem bold). */
    val title = style(1.25f, FontWeight.Bold)

    /** Titles of dialogs and sheets, a list being renamed (1.125rem). */
    val heading = style(1.125f, FontWeight.SemiBold)

    /** Running text and inputs (1rem). */
    val body = style(1f)

    /** The title of a task in a row (.9375rem). */
    val row = style(0.9375f)

    /** Buttons, chips and block headings such as "Overdue" (.875rem); headings use [FontWeight.Bold]. */
    val label = style(0.875f)

    /** Time, place and other details under a task; hints (.8125rem). */
    val meta = style(0.8125f)

    /** Pills, counters and the labels of the bottom bar (.75rem). */
    val small = style(0.75f, lineHeight = 1.2f)

    /** Badges and the smallest print (.6875rem). */
    val tiny = style(0.6875f, lineHeight = 1.2f)

    // A task row stands in lines as high as the web app's: also the first and the last line keep their full height,
    // which Compose cuts short by itself.
    private fun full(rem: Float) = style(rem).copy(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))

    /** The title of a task in a list (`.title`). */
    val rowTitle = full(0.9375f)

    /** The title of a subtask (`ul.sub .title`), and the line under a title (`.meta`). */
    val rowMeta = full(0.8125f)

    /** The list and the counter behind a title (`.lpill`, `.subcount`), and the line under it on a very wide screen. */
    val rowSmall = full(0.75f)

    /** 1rem: what grows with the letters without being text. */
    val rem: TextUnit = size.rem.sp
}

/**
 * Distances. The fixed steps are the ones style.css uses again and again; [rowPad] follows the spacing setting.
 */
@Immutable
class TickSpacing(density: RowDensity = RowDensity.Normal) {
    /** Padding above and below a task row (`--row-pad`). */
    val rowPad: Dp = density.rowPad

    val hair: Dp = 2.dp
    val tight: Dp = 4.dp

    /** Between the parts of a row. */
    val gap: Dp = 6.dp
    val pad: Dp = 8.dp
    val block: Dp = 12.dp

    /** The left and right edge of a screen. */
    val page: Dp = 16.dp

    /** The smallest thing a finger must be able to hit. */
    val touch: Dp = 44.dp
}

/**
 * Corner shapes (the border-radius values of style.css). A colour theme can have its own ([TickPalette.shapes]): Retro
 * is rounder.
 *
 * @property check the tick box.
 * @property control buttons and inputs.
 * @property card cards, the composer.
 * @property checkBorder how thick the line of an empty tick box is.
 * @property checkLarge the larger tick box of an open task.
 */
@Immutable
class TickShapes(
    val check: CornerBasedShape = RoundedCornerShape(4.dp),
    val control: CornerBasedShape = RoundedCornerShape(8.dp),
    val card: CornerBasedShape = RoundedCornerShape(10.dp),
    val checkBorder: Dp = 1.5.dp,
    val checkLarge: CornerBasedShape = RoundedCornerShape(6.dp),
) {
    val small: CornerBasedShape = RoundedCornerShape(6.dp)

    /** Sheets, dialogs and large panels. */
    val sheet: CornerBasedShape = RoundedCornerShape(14.dp)

    /** Chips, pills and round buttons. */
    val pill: CornerBasedShape = RoundedCornerShape(percent = 50)
}
