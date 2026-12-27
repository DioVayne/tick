package nl.detussenpartij.tick.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.tasklist.Counts

/**
 * What the shell has on a wide screen instead of the bottom bar ([Frame.Floating], [Frame.Beside]): the switch between
 * Today and Tasks and the round buttons over the tasks (`.vswitch`, `#fab` and `#mgr-fab` in public/style.css).
 */

/** How wide the content of a screen gets in a window under 1024 dp (`#main`); in a wider one it has all the room between the menu and the third column. */
internal val WIDE_CONTENT = 720.dp

/** How wide the menu beside the screen is (the first column of `#app`). */
internal val SIDE_WIDTH = 220.dp

/**
 * Is a window so low that over the keyboard there is only room for the card a new task is typed in? The web app scrolls
 * its top bar away there, with the page; here the bar stands still, so it goes for as long as the keyboard is there.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun onlyTheCard(typing: Boolean): Boolean = typing && WindowInsets.isImeVisible && LocalWindowInfo.current.containerDpSize.height < 480.dp

/**
 * Today | Tasks: two halves in a tinted tray, the one you are in white with the accent colour. Today has the number of
 * tasks for today, red when one is late.
 *
 * @param today is Today on the screen; [tasks]: a list. On a page (the Calendar) neither is.
 * @param tray the colour of the tray.
 * @param fill the two share the whole width (in the menu); otherwise each is as wide as its name.
 * @param names false: no room for the names, the icons do.
 */
@Composable
internal fun ViewSwitch(counts: Counts, today: Boolean, tasks: Boolean, tray: Color, onToday: () -> Unit, onTasks: () -> Unit, modifier: Modifier = Modifier, fill: Boolean = false, names: Boolean = true) {
    val says = stringResource(R.string.today_switch)
    val description = when {
        counts.due == 0 -> null
        counts.late > 0 -> stringResource(R.string.today_open_count_late, counts.due, counts.late)
        else -> stringResource(R.string.today_open_count, counts.due)
    }
    val tab = modifier.then(if (fill) Modifier.fillMaxWidth() else Modifier).clip(RoundedCornerShape(10.dp)).background(tray).padding(3.dp).semantics { contentDescription = says }.selectableGroup()
    Layout(
        modifier = tab,
        content = {
            SwitchHalf(stringResource(R.string.bb_today), TickIcons.Sun, today, onToday, names, counts.due, counts.late > 0, description)
            SwitchHalf(stringResource(R.string.bb_tasks), TickIcons.Checkbox, tasks, onTasks, names)
        },
    ) { halves, room ->
        val gap = 2.dp.roundToPx()
        // Each gets what it says, and in the menu half of what is left (`flex: 1 1 auto`): the longer one, with its number,
        // takes no room from the other. Without room for both they give way as they are wide.
        val wants = halves.map { it.maxIntrinsicWidth(room.maxHeight) }
        val space = room.maxWidth - gap
        val sum = wants.sum()
        val widths = if (sum > space) listOf(space * wants[0] / sum).let { it + (space - it[0]) } else wants.map { it + if (fill) (space - sum) / 2 else 0 }
        val placed = halves.mapIndexed { i, half -> half.measure(Constraints(minWidth = widths[i], maxWidth = widths[i])) }
        val height = placed.maxOf { it.height }
        layout(if (fill) room.maxWidth else widths.sum() + gap, height) {
            placed[0].placeRelative(0, 0)
            placed[1].placeRelative(widths[0] + gap, 0)
        }
    }
}

@Composable
private fun SwitchHalf(name: String, icon: ImageVector, on: Boolean, onClick: () -> Unit, names: Boolean, count: Int = 0, late: Boolean = false, description: String? = null) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    Row(
        Modifier
            .then(if (on) Modifier.shadow(1.5.dp, shape).background(colors.bg, shape) else Modifier)
            .clip(shape)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics(mergeDescendants = true) {
                selected = on
                if (description != null) contentDescription = description else if (!names) contentDescription = name
            }
            .heightIn(min = 42.dp)
            .widthIn(min = 44.dp)
            .padding(horizontal = if (names) 8.dp else 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (on) colors.link else colors.muted, modifier = Modifier.size(16.dp))
        if (names) {
            Text(
                name, style = TickTheme.type.label, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) colors.link else colors.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (count > 0) Round(ShellNav.badge(count).orEmpty(), if (late) colors.danger else colors.accent, if (late) colors.bg else colors.accentText)
    }
}

/** A number in a coloured round. */
@Composable
private fun Round(text: String, fill: Color, ink: Color, modifier: Modifier = Modifier) = Text(
    text, style = TickTheme.type.tiny, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1, textAlign = TextAlign.Center,
    modifier = modifier.clip(CircleShape).background(fill).widthIn(min = 18.dp).padding(horizontal = 5.dp, vertical = 1.dp),
)

/** The round "+" at the right and, for a page right of the "+" in the bar (Tickmanager), a round button in its own colour at the left. */
@Composable
internal fun BoxScope.RoundButtons(entries: List<Destination>, onOpen: (Destination) -> Unit, onAdd: (() -> Unit)?) {
    val colors = TickTheme.colors
    val entry = entries.firstOrNull { it.order >= 50 }
    if (entry != null) {
        val mark = entry.mark?.invoke()
        val icon = entry.icon
        val name = entry.menuLabel?.invoke() ?: entry.label()
        Box(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            if (icon != null) RoundButton(icon, mark?.description ?: name, mark?.menuTint ?: colors.fill, if (mark?.menuTint != null) colors.managerText else colors.text) { onOpen(entry) }
            val count = ShellNav.badge(mark?.count ?: 0)
            if (count != null) Round(count, colors.fill, colors.muted, Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp))
        }
    }
    if (onAdd != null) Box(Modifier.align(Alignment.BottomEnd).padding(16.dp)) { RoundButton(TickIcons.Plus, stringResource(R.string.ui_new_task), colors.accent, colors.accentText, onAdd) }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, fill: Color, ink: Color, onClick: () -> Unit) = Box(
    Modifier.size(56.dp).shadow(4.dp, CircleShape).background(fill, CircleShape).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
) { Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(24.dp)) }
