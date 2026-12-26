package nl.detussenpartij.tick.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * What a bar over the tasks says, with its [buttons] (`.locbar` and `.invite` in public/style.css): next to each other
 * when the text keeps at least [minText] of the width, or else the buttons under it, on the left.
 *
 * @param gap the room between the text and the drawn buttons under it.
 * @param air the empty part above and under a button that belongs to it ([BarButtonSize.air]).
 */
@Composable
fun BarRow(minText: Dp, gap: Dp, air: Dp, modifier: Modifier = Modifier, text: @Composable () -> Unit, buttons: @Composable () -> Unit) {
    Layout(listOf(text, buttons), modifier.fillMaxWidth()) { (texts, rows), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val row = rows.single().measure(loose)
        val side = constraints.maxWidth - row.width - 10.dp.roundToPx()
        val beside = side >= minText.roundToPx() && row.height <= 60.dp.roundToPx()
        val words = texts.single().measure(loose.copy(maxWidth = if (beside) side else constraints.maxWidth))
        val over = air.roundToPx()
        if (beside) {
            // The empty part of the buttons sticks out: the bar is as high as what is drawn.
            val height = maxOf(words.height, row.height - 2 * over)
            layout(constraints.maxWidth, height) {
                words.placeRelative(0, (height - words.height) / 2)
                row.placeRelative(constraints.maxWidth - row.width, (height - row.height) / 2)
            }
        } else {
            val top = words.height + gap.roundToPx() - over
            layout(constraints.maxWidth, top + row.height - over) {
                words.placeRelative(0, 0)
                row.placeRelative(0, top)
            }
        }
    }
}

/** The two sizes a button in a bar has, as in the web app; [air] makes it 48 dp for a finger. */
enum class BarButtonSize(internal val height: Dp, internal val side: Dp, internal val above: Dp, val air: Dp) {
    /** `button.small`. */
    Small(height = 30.dp, side = 10.dp, above = 2.dp, air = 9.dp),

    /** A plain `button`. */
    Normal(height = 40.dp, side = 14.dp, above = 8.dp, air = 4.dp),
}

/**
 * The button of a bar over the tasks, filled for what is expected ([primary]) and with a thin line otherwise. A finger
 * gets 48 dp: what is empty above and under it belongs to the button ([BarButtonSize.air]).
 *
 * @param says what a screen reader says for it, when that is more than [label].
 */
@Composable
fun BarButton(label: String, size: BarButtonSize, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true, says: String = label, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    val touches = remember { MutableInteractionSource() }
    val fill = if (primary) colors.accent else Color.Transparent
    val ink = if (primary) colors.accentText else colors.text
    Box(
        modifier = modifier
            .clickable(interactionSource = touches, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (says != label) Modifier.semantics { contentDescription = says } else Modifier)
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .clip(shape)
                .background(if (enabled) fill else fill.copy(alpha = fill.alpha * 0.4f))
                .then(if (primary) Modifier else Modifier.border(1.dp, colors.line, shape))
                .indication(touches, ripple())
                .heightIn(min = size.height)
                .padding(horizontal = size.side, vertical = size.above),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = if (size == BarButtonSize.Small) TickTheme.type.meta else TickTheme.type.body, color = if (enabled) ink else ink.copy(alpha = 0.5f), textAlign = TextAlign.Center)
        }
    }
}
