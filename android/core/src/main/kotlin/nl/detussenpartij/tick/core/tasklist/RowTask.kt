package nl.detussenpartij.tick.core.tasklist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task

/**
 * The task of the row a feature's mark is drawn on (`Feature.taskRowSlot`): the slot gets the id, and reads the rest
 * here, so a mark costs no lookup of its own. Null outside a row.
 */
val LocalRowTask = compositionLocalOf<Task?> { null }

/**
 * The time of the row's task has passed but it still waits for its place or trigger ("combining conditions"), as
 * the row itself words it ("from 18:00"); a mark that would say the same twice can leave it out.
 */
val LocalRowWaits = compositionLocalOf { false }

/**
 * A finger on this part of a row is for the row itself: a tap opens the task, holding lifts it. Without it, a small
 * button next to it (the list, "Take it") would get the touch: Compose gives a button smaller than 48 dp the room
 * around it, except where something else takes touches (or is nearer). This does take them, and leaves them to the row.
 */
fun Modifier.touchOfRow(): Modifier = pointerInput(Unit) { }

/**
 * A mark of a feature in the line under the title of a task row, as the small marks in the row of the web app (`.att`, `.ha` in
 * public/render.js): a small icon, and a short [text] behind it (a number) when there is one.
 *
 * @param says what a screen reader says for the mark ("2 attachments").
 */
@Composable
fun RowMark(icon: ImageVector, says: String, modifier: Modifier = Modifier, text: String? = null, tint: Color = TickTheme.colors.muted) {
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    Row(
        modifier = modifier.touchOfRow().clearAndSetSemantics { contentDescription = says },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp * scale))
        if (text != null) Text(text, style = TickTheme.type.meta, color = tint, maxLines = 1)
    }
}
