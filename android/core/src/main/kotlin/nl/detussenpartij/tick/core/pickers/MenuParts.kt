package nl.detussenpartij.tick.core.pickers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme

/** The room beside the lines of a menu (`.menu.sheet` in style.css); the lines have 10 dp of their own. */
val MENU_EDGE: Dp = 8.dp

/**
 * Under this window width a menu is a sheet from the bottom over the whole width, also on a phone on its side and on a
 * tablet held upright (`narrow` in public/popover.js); from there on it is a [PickerFrame] in the middle.
 */
val MENU_WINDOW: Dp = 1024.dp

/** The most width for a calendar or a clock inside such a menu: a day of 130 dp wide is no calendar any more. */
internal val MENU_PICK_WIDTH: Dp = 420.dp

/**
 * A line of a menu (`.menu-item`): what is chosen now is bold on a filled line, with a check mark right after its words.
 *
 * @param muted grey words: a line that is no choice itself but leads to one ("New list…", "Custom…").
 * @param oneLine a name that is too long is cut off, as a list's name is.
 * @param lead what stands before the words.
 */
@Composable
internal fun MenuChoice(text: String, on: Boolean, modifier: Modifier = Modifier, muted: Boolean = false, oneLine: Boolean = false, lead: @Composable (() -> Unit)? = null, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH)
            .clip(TickTheme.shapes.small)
            .background(if (on) colors.sel else Color.Transparent)
            .selectable(selected = on, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        lead?.invoke()
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = text,
                style = TickTheme.type.body,
                fontWeight = if (on) FontWeight.SemiBold else null,
                color = if (muted) colors.muted else colors.text,
                maxLines = if (oneLine) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (on) MenuCheck()
        }
    }
}

/** The check mark behind the words of what is chosen (`' ✓'` in style.css). */
@Composable
fun MenuCheck() = Icon(TickIcons.Check, contentDescription = null, tint = TickTheme.colors.text, modifier = Modifier.padding(start = 4.dp).size(16.dp))

/** The line between the choices and what is no choice (`.menu-sep`). */
@Composable
internal fun MenuLine() = Box(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp).height(1.dp).background(TickTheme.colors.line))

/** "Cancel", the last line of a menu (`.menu-cancel`): grey, in the middle. */
@Composable
fun MenuCancel(onClick: () -> Unit) = Box(
    modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = TOUCH)
        .clip(TickTheme.shapes.small)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 6.dp),
    contentAlignment = Alignment.Center,
) {
    Text(stringResource(LocalPickerTexts.current.cancel), style = TickTheme.type.body, color = TickTheme.colors.muted, textAlign = TextAlign.Center)
}
