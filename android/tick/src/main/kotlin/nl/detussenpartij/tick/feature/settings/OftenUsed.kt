package nl.detussenpartij.tick.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.Dest

/**
 * "Often used", above the rows of the start of Settings: the theme and the text size, the two choices of taste for this
 * phone. It is fixed: at most two rows, and no feature adds one. The controls are the ones of Display itself
 * ([ThemeButtons], [TextSizeRow]), so there is one value and one way to change it, also without a connection.
 *
 * @param onOpen opens a screen: the id of a destination and its argument.
 */
@Composable
internal fun OftenUsed(onOpen: (String, String?) -> Unit) {
    // With the room between two boxes of the page this is 16 dp under the block.
    Column(Modifier.padding(bottom = 4.dp)) {
        Box(Modifier.heightIn(min = 32.dp), contentAlignment = Alignment.TopStart) { RowHeading(stringResource(R.string.nat_often_used), Modifier.padding(bottom = 6.dp)) }
        RowGroup {
            ThemeRow { onOpen(Dest.SETTINGS, OwnSettings.THEME) }
            TextSizeRow(minHeight = HEIGHT)
        }
    }
}

/**
 * The theme: a tap on the name opens Display at it, the three buttons behind it change it here and now. They stand
 * under the name when they do not fit next to it on one line (a narrow window, large text).
 */
@Composable
private fun ThemeRow(onOpen: () -> Unit) {
    val name = stringResource(R.string.set_theme)
    val says = stringResource(R.string.nat_opens_page, name, stringResource(R.string.set_display))
    Layout(
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(TickTheme.colors.card),
        content = {
            Box(
                Modifier.clickable(role = Role.Button, onClick = onOpen).semantics { contentDescription = says }.padding(start = 16.dp, end = GAP),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(name, style = TickTheme.type.body, fontWeight = FontWeight.Medium, color = TickTheme.colors.text, modifier = Modifier.clearAndSetSemantics { })
            }
            ThemeButtons()
        },
    ) { (words, buttons), constraints ->
        val width = constraints.maxWidth
        val edge = EDGE.roundToPx()
        val low = HEIGHT.roundToPx()
        val own = words.maxIntrinsicWidth(Constraints.Infinity)
        val room = width - own - edge
        // As high as with all the room there is: then they stand on one line.
        val oneLine = room > 0 && buttons.minIntrinsicHeight(room) <= buttons.minIntrinsicHeight(WIDE.roundToPx())
        if (oneLine) {
            val right = buttons.measure(Constraints.fixedWidth(room))
            val height = maxOf(low, right.height + 2 * RIM.roundToPx())
            val left = words.measure(Constraints.fixed(own, height))
            layout(width, height) {
                left.placeRelative(0, 0)
                right.placeRelative(own, (height - right.height) / 2)
            }
        } else {
            val left = words.measure(Constraints(minWidth = width, maxWidth = width, minHeight = 48.dp.roundToPx()))
            val under = buttons.measure(Constraints.fixedWidth(width - 2 * edge))
            layout(width, left.height + under.height + edge) {
                left.placeRelative(0, 0)
                under.placeRelative(edge, left.height)
            }
        }
    }
}

/** A row here is a little lower than on a page. */
private val HEIGHT = 60.dp

/** Between the name and the buttons, beside the buttons, and above and under them. */
private val GAP = 12.dp
private val EDGE = 6.dp
private val RIM = 3.dp

/** Wider than three words ever are. */
private val WIDE = 4000.dp
