package nl.detussenpartij.tick.feature.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.MENU_LINE
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickMenu
import nl.detussenpartij.tick.core.design.TickMenuItem
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.logic.DayPart

/**
 * The name above a day of the agenda, or "Overdue" (`.cal-day`). [onAdd]: a new task on this day, with a long press
 * and as an action of a screen reader; nothing on the screen shows it, as the web app does not have it. [first]: right under the buttons.
 */
@Composable
internal fun DayHead(line: AgendaLine.Head, first: Boolean, modifier: Modifier = Modifier, onAdd: (() -> Unit)?) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val add = stringResource(R.string.nat_cal_add)
    val haptic = LocalHapticFeedback.current
    Text(
        text = line.title ?: stringResource(R.string.cal_overdue),
        style = type.row.asWeb(),
        fontWeight = FontWeight.SemiBold,
        color = if (line.day == null) colors.danger else if (line.today) colors.accent else colors.text,
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onAdd == null) Modifier else Modifier.pointerInput(onAdd) {
                    detectTapGestures(onLongPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onAdd()
                    })
                },
            )
            .padding(top = if (first) 12.dp else 16.dp, bottom = 2.dp)
            .semantics {
                heading()
                if (onAdd != null) customActions = listOf(CustomAccessibilityAction(add) { onAdd(); true })
            },
    )
}

/** The line under a row, and the room between two rows (`.cal-row` in the gap of `.cal-agenda`). */
private fun Modifier.row(line: Color): Modifier = padding(top = 4.dp).fillMaxWidth().drawBehind {
    val w = 1.dp.toPx()
    drawRect(line, Offset(0f, size.height - w), Size(size.width, w))
}.padding(bottom = 1.dp)

@Composable
private fun words(time: String?, name: String): AnnotatedString {
    val colors = TickTheme.colors
    val small = TickTheme.type.meta.fontSize
    return remember(time, name, colors, small) {
        buildAnnotatedString {
            if (time != null) {
                withStyle(SpanStyle(color = colors.muted, fontSize = small, fontFeatureSettings = "tnum")) { append(time) }
                append(" ")
            }
            append(name)
        }
    }
}

/**
 * A task at its time (`taskButton` in public/calendarview.js): a tap opens it. [onTick] ticks it: from the small menu
 * of a long press, and as an action of a screen reader; there is no tick box, as the web app has none here.
 */
@Composable
internal fun TaskLine(line: AgendaLine.OfTask, modifier: Modifier = Modifier, onOpen: (() -> Unit)?, onTick: (() -> Unit)?) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val tick = stringResource(R.string.render_check_named, line.task.title)
    var menu by remember { mutableStateOf(false) }
    Row(modifier.row(colors.line), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(TickTheme.shapes.control)
                    // The task the open menu belongs to, as a held row of a list.
                    .then(if (menu) Modifier.background(colors.accent.copy(alpha = 0.12f)).border(MENU_LINE, colors.menuLine, TickTheme.shapes.control) else Modifier)
                    .combinedClickable(
                        enabled = onOpen != null || onTick != null,
                        role = Role.Button,
                        onLongClick = if (onTick != null) ({ menu = true }) else null,
                        onClick = { onOpen?.invoke() },
                    )
                    .semantics { if (onTick != null) customActions = listOf(CustomAccessibilityAction(tick) { onTick(); true }) }
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(words(line.time, line.task.title), style = type.body, color = colors.text, maxLines = if (largeText()) 3 else 1, overflow = TextOverflow.Ellipsis)
            }
            if (onTick != null) {
                TickMenu(menu, onDismiss = { menu = false }, held = true) {
                    TickMenuItem(tick, TickIcons.Check) {
                        menu = false
                        onTick()
                    }
                }
            }
        }
        if (line.date != null) Text(line.date, style = type.meta, color = colors.muted, maxLines = 1)
    }
}

/**
 * An appointment from a linked calendar (`busyItem` in public/calendarview.js): read-only and quiet next to the tasks,
 * with an edge in the colour of its calendar and the calendar's name behind it when there are two or more. One that
 * does not count as busy says so; one from an informational calendar has a broken edge. A screen reader hears it as
 * one sentence. [onClick] is null when there is nothing to choose.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EventLine(line: AgendaLine.OfEvent, modifier: Modifier = Modifier, onClick: (() -> Unit)?) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val ev = line.event
    val title = ev.title.ifEmpty { stringResource(R.string.cal_busy) }
    val time = when (line.part) {
        DayPart.ALL_DAY -> null
        DayPart.FROM -> stringResource(R.string.condall_wait_from, line.time.orEmpty())
        DayPart.UNTIL -> stringResource(R.string.nat_cal_until, line.time.orEmpty())
        DayPart.BETWEEN -> line.time
    }
    val free = if (ev.info) stringResource(R.string.cal_info_label) else if (ev.free) stringResource(R.string.cal_not_busy) else null
    val calendar = line.source?.let { CalendarText.name(it, line.sourceNumber) }
    val from = if (calendar != null) stringResource(R.string.cal_from_calendar_name, calendar) else stringResource(R.string.cal_from_calendar)
    val label = listOfNotNull(title, time ?: stringResource(R.string.apick_allday), free, from).joinToString(", ")
    val source = line.source?.let { CalendarText.color(it, colors.accent, colors.muted) }
    val shape = TickTheme.shapes.control
    val large = largeText()
    val pills: @Composable () -> Unit = {
        if (free != null) Pill(free, colors.fill, colors.muted)
        if (calendar != null && source != null) Pill(calendar, source.copy(alpha = 0.14f).compositeOver(colors.card), colors.text)
    }
    val words = @Composable { Text(words(time, title), style = type.body, fontStyle = FontStyle.Italic, color = colors.muted, maxLines = if (large) 3 else 1, overflow = TextOverflow.Ellipsis) }
    Box(
        modifier = modifier
            .row(colors.line)
            .then(if (onClick != null) Modifier.clip(shape).clickable(role = Role.Button, onClick = onClick) else Modifier)
            .clearAndSetSemantics { contentDescription = label }
            .drawBehind { if (source != null) sourceBar(source, if (onClick != null) shape.topStart.toPx(size, this) else 0f, ev.info) }
            .heightIn(min = 40.dp)
            .padding(start = if (source != null) 9.dp else 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (large) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                words()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { pills() }
            }
        } else {
            OneLine({ words() }, pills)
        }
    }
}

@Composable
private fun Pill(text: String, back: Color, ink: Color) {
    Text(text, style = TickTheme.type.small, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clip(TickTheme.shapes.pill).background(back).padding(horizontal = 6.dp, vertical = 1.dp))
}

/** [name] and the [pills] behind it on one line. The name goes first: a pill there is no room for is left out, as the line of the web app ends there. */
@Composable
private fun OneLine(name: @Composable () -> Unit, pills: @Composable () -> Unit) {
    Layout(contents = listOf(name, pills)) { (names, rest), constraints ->
        val text = names.first().measure(Constraints(maxWidth = constraints.maxWidth))
        val gap = 8.dp.roundToPx()
        var x = text.width
        val placed = ArrayList<Pair<Int, Placeable>>()
        for (pill in rest) {
            val p = pill.measure(Constraints())
            if (x + gap + p.width > constraints.maxWidth) break
            placed += x + gap to p
            x += gap + p.width
        }
        val height = maxOf(text.height, placed.maxOfOrNull { it.second.height } ?: 0)
        layout(constraints.maxWidth, height) {
            text.placeRelative(0, (height - text.height) / 2)
            // A little lower than the middle, where the letters of the name stand.
            for ((at, p) in placed) p.placeRelative(at, (height - p.height) / 2 + 1.dp.roundToPx())
        }
    }
}

/** "Show 30 more days" under the agenda (`.cal-morebtn`). */
@Composable
internal fun MoreDays(modifier: Modifier = Modifier, onClick: () -> Unit) = LineButton(stringResource(R.string.cal_more_days), modifier.padding(top = 12.dp), onClick)

/** A chosen day of the month without anything on it. [onAdd]: a new task on that day. */
@Composable
internal fun NothingOnDay(modifier: Modifier = Modifier, onAdd: (() -> Unit)?) {
    Column(modifier) {
        Text(stringResource(R.string.nat_cal_day_empty), style = TickTheme.type.body, color = TickTheme.colors.muted, modifier = Modifier.padding(vertical = 8.dp))
        if (onAdd != null) LineButton(stringResource(R.string.nat_cal_add), onClick = onAdd)
    }
}

@Composable
private fun LineButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    Box(
        modifier = modifier
            .clip(shape)
            .background(colors.card)
            .border(1.dp, colors.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = 13.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TickTheme.type.body, color = colors.text)
    }
}
