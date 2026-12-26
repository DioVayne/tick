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
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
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
 * The colour of the quiet words in the row: grey, and on a row that was ticked a moment ago (its colours are turned
 * around) one that can be read there. Outside a row it is not set; ask [rowInk].
 */
val LocalRowInk = compositionLocalOf { Color.Unspecified }

/** The colour of a mark in the line under the title: grey, unless the mark asks for attention. */
@Composable
fun rowInk(): Color = LocalRowInk.current.takeOrElse { TickTheme.colors.muted }

/** The letters of the line under the title: a little smaller on a very wide screen, as `.meta` in public/style.css. */
@Composable
fun rowMetaStyle(): TextStyle = if (LocalConfiguration.current.screenWidthDp >= 1024) TickTheme.type.rowSmall else TickTheme.type.rowMeta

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
fun RowMark(icon: ImageVector, says: String, modifier: Modifier = Modifier, text: String? = null, tint: Color = rowInk()) {
    Row(
        modifier = modifier.touchOfRow().clearAndSetSemantics { contentDescription = says },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        RowIcon(icon, tint)
        if (text != null) Text(text, style = rowMetaStyle(), color = tint)
    }
}

/** An icon of 14 dp in a row; it grows with the letters the phone was set to, to stay in proportion to the words next to it. */
@Composable
fun RowIcon(icon: ImageVector, tint: Color, modifier: Modifier = Modifier, says: String? = null) {
    Icon(icon, contentDescription = says, tint = tint, modifier = modifier.size(14.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)))
}
