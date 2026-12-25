package nl.detussenpartij.tick.core.pickers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.TickTheme
import kotlin.math.max

/** The line icons only the pickers and the notes use, drawn as [nl.detussenpartij.tick.core.design.TickIcons] draws its own. */
internal object PickerIcons {
    val ChevronLeft by lazy { line("chevron-left", "M15 5l-7 7 7 7") }
    val ChevronRight by lazy { line("chevron-right", "M9 5l7 7-7 7") }

    /** `clock` in public/icons.js. */
    val Clock by lazy { line("clock", "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2") }

    private fun line(name: String, path: String): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black), // replaced by the tint of Icon()
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
}

/** The smallest height of anything a finger taps in a picker. */
internal val TOUCH = 48.dp

/** A quiet filled area: `color-mix(in srgb, var(--text) 8%, transparent)` in style.css. */
@Composable
internal fun tint(): Color = TickTheme.colors.text.copy(alpha = 0.08f)

/** The frame of a field in a picker: the text colour at 30%, so it shows on the card in the dark as well (`--line` does not). */
@Composable
internal fun outline(): Color = TickTheme.colors.text.copy(alpha = 0.3f)

/** How a [PickerButton] looks. */
internal enum class ButtonLook {
    /** The one that finishes: the accent colour (`button` in style.css). */
    Filled,

    /** A way out: an outline (`button.ghost`). */
    Ghost,

    /** Takes something away: red words, no frame (`.dp-clear`). */
    Danger,

    /** A quiet step inside the picker: words in the link colour. */
    Link,

    /** A quiet choice next to the one that finishes: grey words on a filled pill (`.pill.mini`). */
    Quiet,
}

/** A button of a picker, at least [TOUCH] high; its words wrap instead of being cut off when the text is large. */
@Composable
internal fun PickerButton(text: String, look: ButtonLook, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    val background = when (look) {
        ButtonLook.Filled -> colors.accent
        ButtonLook.Quiet -> tint()
        else -> Color.Transparent
    }
    val color = when (look) {
        ButtonLook.Filled -> colors.accentText
        ButtonLook.Ghost -> colors.text
        ButtonLook.Danger -> colors.danger
        ButtonLook.Link -> colors.link
        ButtonLook.Quiet -> colors.muted
    }
    Box(
        modifier = modifier
            .heightIn(min = TOUCH)
            .clip(shape)
            .background(background)
            .then(if (look == ButtonLook.Ghost) Modifier.border(1.dp, colors.line, shape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = if (look == ButtonLook.Link) 4.dp else 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = if (look == ButtonLook.Link) TickTheme.type.meta else TickTheme.type.label,
            fontWeight = if (look == ButtonLook.Filled) FontWeight.SemiBold else null,
            color = color,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The bottom line of a picker (`.dp-foot`): [start] at the left and [end] at the right on one line when both fit,
 * otherwise [start] above and [end] below it at the right, so that large text is never cut off.
 */
@Composable
internal fun FootRow(modifier: Modifier = Modifier, gap: Dp = 8.dp, start: @Composable () -> Unit, end: @Composable () -> Unit) {
    Layout(contents = listOf(start, end), modifier = modifier) { (starts, ends), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val right = ends.map { it.measure(loose) }
        val rightWidth = right.maxOfOrNull { it.width } ?: 0
        val rightHeight = right.maxOfOrNull { it.height } ?: 0
        val space = gap.roundToPx()
        // What the start would like to be, to see whether both fit on one line.
        val wanted = starts.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0
        val oneLine = !constraints.hasBoundedWidth || wanted + space + rightWidth <= constraints.maxWidth
        val left = starts.map { it.measure(if (oneLine) loose.copy(maxWidth = max(0, loose.maxWidth - rightWidth - space)) else loose) }
        val leftHeight = left.maxOfOrNull { it.height } ?: 0
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else (left.maxOfOrNull { it.width } ?: 0) + space + rightWidth
        val height = if (oneLine) max(leftHeight, rightHeight) else leftHeight + (if (leftHeight > 0) space else 0) + rightHeight
        layout(width, height.coerceIn(constraints.minHeight, max(constraints.minHeight, constraints.maxHeight))) {
            if (oneLine) {
                left.forEach { it.placeRelative(0, (height - it.height) / 2) }
                right.forEach { it.placeRelative(width - it.width, (height - it.height) / 2) }
            } else {
                left.forEach { it.placeRelative(0, 0) }
                right.forEach { it.placeRelative(width - it.width, height - it.height) }
            }
        }
    }
}

/** A dashed outline with round ends (the quick times of the date picker: `1px dashed`). */
internal fun Modifier.dashedPill(color: Color, width: Dp = 1.dp): Modifier = drawBehind {
    val stroke = width.toPx()
    val dash = 3.dp.toPx()
    drawRoundRect(
        color = color,
        topLeft = Offset(stroke / 2, stroke / 2),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius((size.height - stroke) / 2),
        style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))),
    )
}
