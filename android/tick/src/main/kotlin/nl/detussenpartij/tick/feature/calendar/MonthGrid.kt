package nl.detussenpartij.tick.feature.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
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
 * The sizes of a day of the month, growing with the text up to one and a half times: a column is a seventh of the
 * screen, so larger does not fit. Every week is as high as the others, whatever is on it: low enough that the chosen
 * day under the month is in view on a phone, and never lower than a finger needs.
 *
 * @param scale how large the text is next to the standard size.
 * @property wide the month is wide: the things on a day are blocks with their names instead of bars.
 * @param low a low window: the weeks are a little lower, so more of the day under the month is in view. Not with large text.
 */
@Immutable
internal data class CellSizes(private val scale: Float, val wide: Boolean, private val low: Boolean = false) {
    val text: Float = scale.coerceIn(0.8f, 1.5f)
    private val room: Float = text.coerceAtLeast(1f)

    val number: Dp = (if (wide) 28.dp else 22.dp) * room

    /** With large text "+3" does not fit next to the number of the day: then it stands under the bars. */
    val moreUnder: Boolean = !wide && room > 1.1f
    private val lower: Boolean = low && !moreUnder
    val item: Dp = if (wide) 20.dp * room else if (lower) 3.dp else 4.dp
    private val more: Dp = 16.dp * room

    val height: Dp = (top(CalendarRules.MAX_SHOWN) + (if (moreUnder) more else 0.dp) + EDGE + LINE).coerceAtLeast(if (lower) 44.dp else 48.dp)

    /** How high a month of six weeks is, the names of the weekdays included. */
    val month: Dp get() = 26.dp * room + height * 6

    /** Where thing [i] of a day starts. */
    fun top(i: Int): Dp = TOP + number + 1.dp + (item + GAP) * i

    companion object {
        val TOP = 3.dp
        private val EDGE = 2.dp
        val GAP = 2.dp
        val LINE = 1.dp

        /** So far from the sides of a day the things on it stay: clear of the line around the chosen day, as [TOP]. */
        val SIDE = 5.dp
    }
}

/**
 * How the month and the chosen day share the screen: under each other, or ([side]) next to each other where a month of
 * six weeks would leave no room for the day (a phone on its side, a tablet lying down) and the window is wide enough
 * for two. Everything scrolls, so with large text on a narrow phone the day is a swipe further down.
 *
 * @property wide the month has room for the names of what is on a day, and [low] it has to be as low as it can (see [CellSizes]).
 */
@Immutable
internal data class MonthLayout(val side: Boolean, val wide: Boolean, val low: Boolean) {
    companion object {
        /** The part of the width the month gets next to the day. */
        const val SHARE = 0.55f

        private val WIDE = 600.dp
        private val TWO = 560.dp

        /** The buttons above the month, and the name of the day with one line under it. */
        private val AROUND = 180.dp
        private val BUTTONS = 90.dp

        fun of(width: Dp, height: Dp, scale: Float): MonthLayout {
            val wide = width > WIDE
            val fits = CellSizes(scale, wide).month + AROUND * scale.coerceAtLeast(1f) <= height
            if (fits || width < TWO) return MonthLayout(side = false, wide = wide, low = !fits)
            val names = width * SHARE > WIDE
            return MonthLayout(side = true, wide = names, low = !names && CellSizes(scale, false).month + BUTTONS * scale.coerceAtLeast(1f) > height)
        }
    }
}

/** How large the text is next to the standard size. */
@Composable
internal fun textScale(): Float = with(LocalDensity.current) { TickTheme.type.body.fontSize.toDp() / 16.dp }

/** What a finger does in the month. [onAdd] (a long press on a day) is null when there is no such thing as "a new task on this day". */
@Immutable
internal class MonthActions(val onDay: (LocalDate) -> Unit, val onAdd: ((LocalDate) -> Unit)?)

/**
 * The month of the Calendar: a grid with lines, the weekdays on top, and on each day a bar for each of the first three
 * tasks and appointments and "+3" for the rest; on a wide one ([MonthLayout.wide]) blocks with their names. A swipe shows
 * another month.
 *
 * A tap anywhere on a day chooses it ([chosen], with a line around it): what is on it stands under or next to the
 * month. A screen reader hears each day as its whole date with what is on it ("Wednesday 9 January 2030, today, 2
 * tasks, 1 appointment"), and that the chosen one is selected.
 */
@Composable
internal fun MonthGrid(month: YearMonth, chosen: LocalDate, today: LocalDate, weekStart: WeekStart, cells: Map<LocalDate, DayCell>, formats: PickerFormats, layout: MonthLayout, actions: MonthActions, onMonth: (YearMonth) -> Unit, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val line = colors.line
    val scale = textScale()
    val sizes = remember(scale, layout) { CellSizes(scale, layout.wide, layout.low) }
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
                    Row(Modifier.fillMaxWidth()) {
                        for (day in week) Day(day.day, day.inMonth, day.day == today, day.inMonth && day.day == chosen, cells[day.day], formats, sizes, actions, Modifier.weight(1f).height(sizes.height))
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
private fun Day(day: LocalDate, inMonth: Boolean, today: Boolean, chosen: Boolean, cell: DayCell?, formats: PickerFormats, sizes: CellSizes, actions: MonthActions, modifier: Modifier) {
    val colors = TickTheme.colors
    val todayText = stringResource(R.string.cal_today)
    val tasks = cell?.tasks ?: 0
    val events = cell?.events ?: 0
    val tasksText = if (tasks == 1) stringResource(R.string.nat_cal_tasks_one) else if (tasks > 1) stringResource(R.string.nat_cal_tasks, tasks) else null
    val eventsText = if (events == 1) stringResource(R.string.nat_cal_events_one) else if (events > 1) stringResource(R.string.nat_cal_events, events) else null
    val label = remember(day, today, tasksText, eventsText, todayText, formats) {
        listOfNotNull(formats.day(day), todayText.takeIf { today }, tasksText, eventsText).joinToString(", ")
    }
    val add = actions.onAdd
    Box(
        modifier = modifier
            .background(if (inMonth) colors.card else Color.Transparent)
            .drawBehind {
                lines(colors.line)
                if (chosen) mark(colors.accent, colors.menuLine)
                if (cell != null && !sizes.wide) bars(cell, sizes, colors.accent, colors.muted)
            }
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = if (add != null) stringResource(R.string.nat_cal_add) else null,
                onLongClick = if (add != null) ({ add(day) }) else null,
            ) { actions.onDay(day) }
            .clearAndSetSemantics {
                contentDescription = label
                // Only on the one that is: the others would each say "not selected".
                if (chosen) selected = true
            },
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = CellSizes.TOP, end = CellSizes.SIDE)
                .heightIn(min = sizes.number)
                .widthIn(min = sizes.number)
                .then(if (today) Modifier.clip(CircleShape).background(colors.accent) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Text(day.dayOfMonth.toString(), style = cellText(13f, sizes), fontWeight = if (chosen) FontWeight.SemiBold else null, color = if (today) colors.accentText else if (inMonth) colors.text else colors.muted, maxLines = 1, softWrap = false)
        }
        if (cell != null) {
            if (sizes.wide) cell.shown.forEachIndexed { i, item -> Chip(item, sizes, Modifier.offset(y = sizes.top(i))) }
            if (cell.more > 0) {
                Box(
                    modifier = Modifier
                        .offset(y = if (sizes.moreUnder) sizes.top(cell.shown.size) else CellSizes.TOP)
                        .height(if (sizes.moreUnder) 16.dp * sizes.text else sizes.number)
                        .padding(start = CellSizes.SIDE - 1.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    // The whole of it where there is room: a screen reader has the numbers of tasks and appointments.
                    Text(if (sizes.wide) stringResource(R.string.cal_more, cell.more) else "+${cell.more}", style = cellText(11f, sizes), color = colors.link, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/** The chosen day: a line around it, inside the lines of the grid, and a little of the accent colour in it. Today keeps its filled circle. */
private fun DrawScope.mark(fill: Color, line: Color) {
    val w = 2.dp.toPx()
    val grid = CellSizes.LINE.toPx()
    val at = Offset(w / 2, w / 2)
    val inside = Size(size.width - grid - w, size.height - grid - w)
    val radius = CornerRadius(6.dp.toPx())
    drawRoundRect(fill.copy(alpha = 0.12f), at, inside, radius)
    drawRoundRect(line, at, inside, radius, Stroke(w))
}

/** The things of a day as bars: a task in the accent colour, an appointment in the colour of its calendar, lighter, and lighter still when it does not count as busy. */
private fun DrawScope.bars(cell: DayCell, sizes: CellSizes, accent: Color, muted: Color) {
    val left = CellSizes.SIDE.toPx()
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
            .padding(start = CellSizes.SIDE - 1.dp, end = CellSizes.SIDE - 1.dp + CellSizes.LINE)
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
