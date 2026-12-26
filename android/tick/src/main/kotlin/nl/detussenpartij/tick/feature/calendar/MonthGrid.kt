package nl.detussenpartij.tick.feature.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.drop
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.pickers.PickerFormats
import nl.detussenpartij.tick.logic.TaskCalendar
import nl.detussenpartij.tick.logic.WeekStart
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** The pager counts months from the one the screen opened on: this many back and as many forward (over 80 years). */
private const val MONTHS_BACK = 1000

/**
 * The sizes of a day of the month (`.cal-cell`, `.cal-num`, `.cal-chip` and `.cal-more` in style.css), growing with
 * the text up to one and a half times: a column is a seventh of the screen, so larger does not fit.
 *
 * @param scale how large the text is next to the standard size.
 * @property wide a wide window: the things on a day are blocks with their names instead of bars.
 */
@Immutable
internal data class CellSizes(private val scale: Float, val wide: Boolean) {
    val text: Float = scale.coerceIn(0.8f, 1.5f)
    private val room: Float = text.coerceAtLeast(1f)

    val number: Dp = 28.dp * room
    val item: Dp = if (wide) 40.dp * room else 6.dp
    private val more: Dp = 40.dp * room
    private val least: Dp = (if (wide) 88.dp else 64.dp) * room

    /** Where thing [i] of a day starts. */
    fun top(i: Int): Dp = EDGE + number + GAP + (item + GAP) * i

    /** How high a day with [cell] on it is, its line at the bottom included. */
    fun height(cell: DayCell?): Dp {
        val things = cell?.shown?.size ?: 0
        val filled = EDGE + number + (GAP + item) * things + (if (cell != null && cell.more > 0) GAP + more else 0.dp) + EDGE + LINE
        return maxOf(least, filled)
    }

    /** Which thing of [cell] is at [y] below the top of the day; null between the number and "+3 more", and next to them. */
    fun at(y: Dp, cell: DayCell?): CellItem? = cell?.shown?.withIndex()?.firstOrNull { (i, _) -> y >= top(i) - GAP / 2 && y < top(i) + item + GAP / 2 }?.value

    companion object {
        val EDGE = 2.dp
        val GAP = 2.dp
        val LINE = 1.dp
    }
}

/** What a finger does in the month. [onAdd] (a long press on a day) is null when there is no such thing as "a new task on this day". */
@Immutable
internal class MonthActions(val onDay: (LocalDate) -> Unit, val onItem: (CellItem) -> Unit, val onAdd: ((LocalDate) -> Unit)?)

/**
 * The month of the Calendar (`monthView` in public/calendarview.js): a grid with lines, the weekdays on top, and on
 * each day a bar for each of the first three tasks and appointments and "+3 more" for the rest; on a wide window
 * ([wide]) blocks with their names. The weeks are as high as what is on them. A swipe shows another month.
 *
 * A tap on a day opens the agenda from that day; a tap right on a bar opens what it stands for. A screen reader hears
 * each day as its whole date with what is on it ("Wednesday 9 January 2030, today, 2 tasks, 1 appointment").
 */
@Composable
internal fun MonthGrid(month: YearMonth, today: LocalDate, weekStart: WeekStart, cells: Map<LocalDate, DayCell>, formats: PickerFormats, wide: Boolean, actions: MonthActions, onMonth: (YearMonth) -> Unit, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val line = colors.line
    val scale = with(LocalDensity.current) { type.body.fontSize.toDp() / 16.dp }
    val sizes = remember(scale, wide) { CellSizes(scale, wide) }
    Column(
        modifier.fillMaxWidth().drawBehind {
            // The line on the left and on top; every day draws the ones on its right and under it.
            val w = CellSizes.LINE.toPx()
            drawRect(line, size = Size(size.width, w))
            drawRect(line, size = Size(w, size.height))
        }.padding(start = CellSizes.LINE, top = CellSizes.LINE),
    ) {
        // The names of the columns; a screen reader hears the whole date on each day instead.
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            for (day in weekStart.days) {
                Text(
                    text = formats.weekday(day),
                    style = cellText(12f, sizes),
                    color = colors.muted,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.weight(1f).drawBehind { lines(line) }.padding(start = 2.dp, top = 4.dp, end = 3.dp, bottom = 5.dp),
                )
            }
        }
        Months(month, onMonth) { page ->
            val weeks = remember(page, weekStart) { TaskCalendar.monthGrid(page, weekStart) }
            Column(Modifier.fillMaxWidth()) {
                for (week in weeks) {
                    val height = week.maxOf { sizes.height(cells[it.day]) }
                    Row(Modifier.fillMaxWidth()) {
                        for (day in week) Day(day.day, day.inMonth, day.day == today, cells[day.day], formats, sizes, actions, Modifier.weight(1f).height(height))
                    }
                }
            }
        }
    }
}

/** The text in a day: [px] is its size in style.css at the standard text size. */
@Composable
private fun cellText(px: Float, sizes: CellSizes): TextStyle = with(LocalDensity.current) { TickTheme.type.small.copy(fontSize = (px * sizes.text).dp.toSp()).asWeb() }

/** The lines on the right and at the bottom of a day. */
private fun DrawScope.lines(color: Color) {
    val w = CellSizes.LINE.toPx()
    drawRect(color, Offset(size.width - w, 0f), Size(w, size.height))
    drawRect(color, Offset(0f, size.height - w), Size(size.width, w))
}

/**
 * The months next to each other, one on the screen: a swipe goes to the next or the one before ([onMonth]), and when
 * [month] changes (an arrow, Today) the pages follow. As high as the month on the screen.
 */
@Composable
private fun Months(month: YearMonth, onMonth: (YearMonth) -> Unit, page: @Composable (YearMonth) -> Unit) {
    val motion = LocalMotion.current
    val moved by rememberUpdatedState(onMonth)
    // The month of the middle page; kept with the pager's own page, so both come back together after a rotation.
    val baseIndex = rememberSaveable { month.year * 12L + (month.monthValue - 1) }
    val base = remember(baseIndex) { YearMonth.of(Math.floorDiv(baseIndex, 12L).toInt(), Math.floorMod(baseIndex, 12L).toInt() + 1) }
    val pager = rememberPagerState(initialPage = MONTHS_BACK) { MONTHS_BACK * 2 + 1 }
    // A page that settles moves the screen only when a finger brought it there: a page the arrows asked for may pass
    // other months on its way.
    var swiped by remember { mutableStateOf(false) }
    LaunchedEffect(pager) {
        pager.interactionSource.interactions.collect { if (it is DragInteraction.Start) swiped = true }
    }
    LaunchedEffect(pager, base) {
        snapshotFlow { pager.settledPage }.drop(1).collect { settled ->
            if (swiped) {
                swiped = false
                moved(base.plusMonths((settled - MONTHS_BACK).toLong()))
            }
        }
    }
    LaunchedEffect(month) {
        val target = (MONTHS_BACK + ChronoUnit.MONTHS.between(base, month)).toInt().coerceIn(0, MONTHS_BACK * 2)
        if (pager.targetPage != target || pager.currentPage != target) {
            swiped = false
            if (motion) pager.animateScrollToPage(target) else pager.scrollToPage(target)
        }
    }
    HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, key = { it }) { index ->
        page(base.plusMonths((index - MONTHS_BACK).toLong()))
    }
}

@Composable
private fun Day(day: LocalDate, inMonth: Boolean, today: Boolean, cell: DayCell?, formats: PickerFormats, sizes: CellSizes, actions: MonthActions, modifier: Modifier) {
    val colors = TickTheme.colors
    val todayText = stringResource(R.string.cal_today)
    val tasks = cell?.tasks ?: 0
    val events = cell?.events ?: 0
    val tasksText = if (tasks == 1) stringResource(R.string.nat_cal_tasks_one) else if (tasks > 1) stringResource(R.string.nat_cal_tasks, tasks) else null
    val eventsText = if (events == 1) stringResource(R.string.nat_cal_events_one) else if (events > 1) stringResource(R.string.nat_cal_events, events) else null
    val label = remember(day, today, tasksText, eventsText, todayText, formats) {
        listOfNotNull(formats.day(day), todayText.takeIf { today }, tasksText, eventsText).joinToString(", ")
    }
    // Where the finger is while it is down. A bar is too low to be a button of its own (its room to touch would
    // cover the day), so the day decides what was tapped; a tap of a screen reader has no place and means the day.
    val finger = remember { arrayOfNulls<Offset>(1) }
    val density = LocalDensity.current
    val add = actions.onAdd
    Box(
        modifier = modifier
            .background(if (inMonth) colors.card else Color.Transparent)
            .drawBehind {
                lines(colors.line)
                if (cell != null && !sizes.wide) bars(cell, sizes, colors.accent, colors.muted)
            }
            .pointerInput(finger) {
                awaitEachGesture {
                    finger[0] = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
                    do {
                        // The last pass: the tap has been dealt with by then.
                        val event = awaitPointerEvent(PointerEventPass.Final)
                    } while (event.changes.any { it.pressed })
                    finger[0] = null
                }
            }
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = if (add != null) stringResource(R.string.nat_cal_add) else null,
                onLongClick = if (add != null) ({ add(day) }) else null,
            ) {
                val hit = finger[0]?.let { sizes.at(with(density) { it.y.toDp() }, cell) }
                if (hit != null && !(hit is CellItem.OfEvent && hit.choice == null)) actions.onItem(hit) else actions.onDay(day)
            }
            .clearAndSetSemantics { contentDescription = label },
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = CellSizes.EDGE, end = CellSizes.EDGE + CellSizes.LINE)
                .heightIn(min = sizes.number)
                .widthIn(min = sizes.number)
                .then(if (today) Modifier.clip(CircleShape).background(colors.accent) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Text(day.dayOfMonth.toString(), style = cellText(13f, sizes), color = if (today) colors.accentText else if (inMonth) colors.text else colors.muted, maxLines = 1, softWrap = false)
        }
        if (cell != null) {
            if (sizes.wide) cell.shown.forEachIndexed { i, item -> Chip(item, sizes, Modifier.offset(y = sizes.top(i))) }
            if (cell.more > 0) {
                Box(
                    modifier = Modifier.offset(y = sizes.top(cell.shown.size)).height(40.dp * sizes.text.coerceAtLeast(1f)).padding(start = 6.dp, end = 5.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(stringResource(R.string.cal_more, cell.more), style = cellText(11f, sizes), color = colors.link, maxLines = 2)
                }
            }
        }
    }
}

/** The things of a day as bars: a task in the accent colour, an appointment in the colour of its calendar, lighter, and lighter still when it does not count as busy. */
private fun DrawScope.bars(cell: DayCell, sizes: CellSizes, accent: Color, muted: Color) {
    val left = CellSizes.EDGE.toPx()
    val size = Size(size.width - left * 2 - CellSizes.LINE.toPx(), sizes.item.toPx())
    cell.shown.forEachIndexed { i, item ->
        val color = when (item) {
            is CellItem.OfTask -> accent
            is CellItem.OfEvent -> CalendarText.color(item.source, accent, muted).copy(alpha = if (item.event.free) 0.18f else 0.45f)
        }
        drawRoundRect(color, Offset(left, sizes.top(i).toPx()), size, CornerRadius(size.height / 2))
    }
}

/** A task or an appointment of a day on a wide window: a block with its name (`.cal-chip`). */
@Composable
private fun Chip(item: CellItem, sizes: CellSizes, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val event = item as? CellItem.OfEvent
    val name = when (item) {
        is CellItem.OfTask -> item.title
        is CellItem.OfEvent -> item.event.title.ifEmpty { stringResource(R.string.cal_busy) }
    }
    val fade = if (event?.event?.free == true) 0.6f else 1f
    val bar = event?.source?.let { CalendarText.color(it, colors.accent, colors.muted).copy(alpha = fade) }
    Box(
        modifier = modifier
            .padding(start = CellSizes.EDGE, end = CellSizes.EDGE + CellSizes.LINE)
            .fillMaxWidth()
            .height(sizes.item)
            .drawBehind {
                val radius = CornerRadius(4.dp.toPx())
                if (event == null) {
                    drawRoundRect(colors.fill, cornerRadius = radius)
                } else {
                    val w = 1.dp.toPx()
                    val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))
                    drawRoundRect(colors.line.copy(alpha = fade), Offset(w / 2, w / 2), Size(size.width - w, size.height - w), radius, Stroke(w, pathEffect = dash))
                    if (bar != null) sourceBar(bar, 4.dp.toPx(), event.event.info)
                }
            }
            .padding(start = if (bar != null) 9.dp else if (event != null) 5.dp else 4.dp, end = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = name,
            style = cellText(11f, sizes),
            fontStyle = if (event != null) FontStyle.Italic else null,
            color = if (event != null) colors.muted.copy(alpha = fade) else colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The left edge of an appointment in the colour of its calendar (`border-left: 3px` of `.cal-busy.src`), following
 * corners of [radius]; broken for one from an informational calendar.
 */
internal fun DrawScope.sourceBar(color: Color, radius: Float, broken: Boolean) {
    val wide = 3.dp.toPx()
    val r = radius.coerceAtMost(size.height / 2)
    val shape = Path().apply {
        // The outer edge, and back along the inner one: 3 dp in at the side, narrowing to nothing over the corners.
        moveTo(maxOf(r, wide), 0f)
        lineTo(r, 0f)
        if (r > 0) quarter(0f, 0f, r, r, 270f, -90f) else lineTo(0f, 0f)
        lineTo(0f, size.height - r)
        if (r > 0) quarter(0f, size.height - r * 2, r, r, 180f, -90f) else lineTo(0f, size.height)
        lineTo(maxOf(r, wide), size.height)
        if (r > wide) {
            quarter(wide, size.height - r * 2, r - wide, r, 90f, 90f)
            lineTo(wide, r)
            quarter(wide, 0f, r - wide, r, 180f, 90f)
        } else {
            lineTo(wide, size.height)
            lineTo(wide, 0f)
        }
        close()
    }
    if (!broken) return drawPath(shape, color)
    val dash = 6.dp.toPx()
    var y = 0f
    while (y < size.height) {
        clipRect(top = y, bottom = minOf(y + dash, size.height)) { drawPath(shape, color) }
        y += dash * 1.5f
    }
}

/** A quarter of the oval with radii [rx] and [ry] whose box starts at ([x], [y]). */
private fun Path.quarter(x: Float, y: Float, rx: Float, ry: Float, start: Float, sweep: Float) =
    arcTo(Rect(x, y, x + rx * 2, y + ry * 2), start, sweep, forceMoveTo = false)
