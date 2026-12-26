package nl.detussenpartij.tick.core.taskedit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.detussenpartij.tick.core.design.TickTheme

/** A card of the detail panel (`.rgroup`, `.detail-card`): of the panel itself, and of a line that is a section of its own. */
@Composable
fun PanelCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.sheet
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp).clip(shape).background(colors.card).border(1.dp, colors.line, shape),
        content = content,
    )
}

/**
 * "DESCRIPTION", "SUBTASKS": small capitals above a card (`.dsect > h3`).
 *
 * @param end what stands at the end of the line (the button "Split with AI" of the subtasks).
 */
@Composable
fun PanelHeading(text: String, end: (@Composable () -> Unit)? = null) {
    val words: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            text.uppercase(),
            style = TickTheme.type.small.copy(letterSpacing = 0.9.sp),
            color = TickTheme.colors.muted,
            fontWeight = FontWeight.SemiBold,
            modifier = modifier.semantics { heading() },
        )
    }
    if (end == null) {
        words(Modifier.padding(start = 26.dp, end = 26.dp, top = 18.dp))
        return
    }
    // The button is 48 dp to tap: the words stand on its middle, and the card below stays where it is.
    Row(
        Modifier.fillMaxWidth().padding(start = 26.dp, end = 12.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        words(Modifier.weight(1f))
        end()
    }
}
