package nl.detussenpartij.tick.feature.calendar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.drop
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.pickers.DatePickerState
import nl.detussenpartij.tick.core.pickers.PickerFormats
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** A month is always drawn as six weeks (the last ones run into the next month), so nothing under it moves. */
private const val WEEKS = CalendarRules.WEEKS

/** The pager counts months from the one the screen opened on: this many back and as many forward (over 80 years). */
private const val MONTHS_BACK = 1000

/** How high a day is; a little more with large text, so the number and the stripes under it keep their room. */
@Composable
private fun cellHeight(): Dp = 48.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)

/**
 * The month of the Calendar (`monthView` in public/calendarview.js, as it looks on a phone): its name with "Today"
 * and the arrows, the weekdays, and the days with a dot for each task and a stripe for each appointment. A swipe or an arrow shows
 * another month, a tap picks a day in [state]. Today has a filled circle; the chosen day stands in a frame.
 *
 * A screen reader hears each day as its whole date with what is on it ("Wednesday 9 January 2030, today, 2 tasks, 1
 * appointment").
 */
@Composable
internal fun MonthBlock(state: DatePickerState, cells: Map<LocalDate, DayCell>, formats: PickerFormats, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    Column(modifier.fillMaxWidth().padding(horizontal = sp.pad)) {
        Row(Modifier.fillMaxWidth().padding(start = sp.pad), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formats.month(state.month),
                style = type.heading,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(TickTheme.shapes.control)
                    .clickable(role = Role.Button) {
                        state.pick(state.today)
                    }
                    .padding(horizontal = sp.block),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.cal_today), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.link, maxLines = 1)
            }
            MonthArrow(CalendarIcons.Left, stringResource(R.string.dp_prev)) { state.shiftMonth(-1) }
            MonthArrow(CalendarIcons.Right, stringResource(R.string.dp_next)) { state.shiftMonth(1) }
        }
        // The names of the columns; a screen reader hears the whole date on each day instead.
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            for (day in state.weekdays) {
                Text(
                    text = formats.weekday(day),
                    style = type.small,
                    color = colors.muted,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(vertical = sp.tight),
                )
            }
        }
        Months(state) { month -> MonthDays(month, state, cells, formats) }
    }
}

/**
 * The months next to each other, one on the screen: a swipe goes to the next or the one before, and when [state]
 * moves to another month (an arrow, Today, a day of another month) the pages follow. As the months of the date picker.
 */
@Composable
private fun Months(state: DatePickerState, page: @Composable (YearMonth) -> Unit) {
    val motion = LocalMotion.current
    // The month of the middle page; kept with the pager's own page, so both come back together after a rotation.
    val baseIndex = rememberSaveable { state.month.year * 12L + (state.month.monthValue - 1) }
    val base = remember(baseIndex) { YearMonth.of(Math.floorDiv(baseIndex, 12L).toInt(), Math.floorMod(baseIndex, 12L).toInt() + 1) }
    val pager = rememberPagerState(initialPage = MONTHS_BACK) { MONTHS_BACK * 2 + 1 }
    // A page that settles moves the state only when a finger brought it there: a page the arrows asked for may pass
    // other months on its way.
    var swiped by remember { mutableStateOf(false) }
    LaunchedEffect(pager) {
        pager.interactionSource.interactions.collect { if (it is DragInteraction.Start) swiped = true }
    }
    LaunchedEffect(pager, base) {
        snapshotFlow { pager.settledPage }.drop(1).collect { settled ->
            if (swiped) {
                swiped = false
                state.showMonth(base.plusMonths((settled - MONTHS_BACK).toLong()))
            }
        }
    }
    LaunchedEffect(state.month) {
        val target = (MONTHS_BACK + ChronoUnit.MONTHS.between(base, state.month)).toInt().coerceIn(0, MONTHS_BACK * 2)
        if (pager.targetPage != target || pager.currentPage != target) {
            swiped = false
            if (motion) pager.animateScrollToPage(target) else pager.scrollToPage(target)
        }
    }
    HorizontalPager(
        state = pager,
        modifier = Modifier.fillMaxWidth().height(cellHeight() * WEEKS),
        verticalAlignment = Alignment.Top,
        key = { it },
    ) { index ->
        page(base.plusMonths((index - MONTHS_BACK).toLong()))
    }
}

@Composable
private fun MonthDays(month: YearMonth, state: DatePickerState, cells: Map<LocalDate, DayCell>, formats: PickerFormats) {
    val weeks = remember(month, state.weekStart) { CalendarRules.weeks(month, state.weekStart) }
    val height = cellHeight()
    Column(Modifier.fillMaxWidth()) {
        for (week in weeks) {
            Row(Modifier.fillMaxWidth()) {
                for (cell in week) {
                    Day(
                        day = cell.day, inMonth = cell.inMonth, today = cell.day == state.today, chosen = cell.day == state.selected,
                        content = cells[cell.day], formats = formats, modifier = Modifier.weight(1f).height(height),
                    ) { state.pick(cell.day) }
                }
            }
        }
    }
}

@Composable
private fun Day(day: LocalDate, inMonth: Boolean, today: Boolean, chosen: Boolean, content: DayCell?, formats: PickerFormats, modifier: Modifier, onPick: () -> Unit) {
    val colors = TickTheme.colors
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
    val shape = RoundedCornerShape(10.dp)
    val todayText = stringResource(R.string.cal_today)
    val tasks = content?.tasks ?: 0
    val events = content?.events ?: 0
    val tasksText = if (tasks == 1) stringResource(R.string.nat_cal_tasks_one) else if (tasks > 1) stringResource(R.string.nat_cal_tasks, tasks) else null
    val eventsText = if (events == 1) stringResource(R.string.nat_cal_events_one) else if (events > 1) stringResource(R.string.nat_cal_events, events) else null
    val label = remember(day, today, tasksText, eventsText, todayText, formats) {
        listOfNotNull(formats.day(day), todayText.takeIf { today }, tasksText, eventsText).joinToString(", ")
    }
    Box(
        modifier = modifier
            .padding(1.dp)
            .clip(shape)
            .then(if (chosen) Modifier.background(colors.sel).border(1.5.dp, colors.accent, shape) else Modifier)
            .clickable(role = Role.Button, onClick = onPick)
            .semantics {
                contentDescription = label
                selected = chosen
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier.padding(top = 4.dp).size(28.dp * scale).clip(CircleShape).background(if (today) colors.accent else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = day.dayOfMonth.toString(),
                    style = TickTheme.type.label,
                    fontWeight = if (today || chosen) FontWeight.SemiBold else null,
                    color = when {
                        today -> colors.accentText
                        !inMonth -> colors.muted.copy(alpha = 0.6f)
                        else -> colors.text
                    },
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
            if (content != null) Marks(content, faded = !inMonth, modifier = Modifier.padding(top = 3.dp))
        }
    }
}

/**
 * What is on a day, in order of time: a dot for a task (the accent colour), a stripe for an appointment (the colour of
 * its calendar, lighter when it does not count as busy); a small plus for more.
 */
@Composable
private fun Marks(cell: DayCell, faded: Boolean, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val fade = if (faded) 0.45f else 1f
    Row(modifier.height(6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        for (mark in cell.marks) {
            if (!mark.event) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(colors.accent.copy(alpha = fade)))
            } else {
                val color = CalendarText.color(mark.source, colors.accent, colors.muted)
                Box(Modifier.size(width = 10.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(color.copy(alpha = (if (mark.quiet) 0.45f else 1f) * fade)))
            }
        }
        if (cell.more > 0) {
            val ink = colors.muted.copy(alpha = fade)
            Canvas(Modifier.size(6.dp)) {
                val w = 1.5.dp.toPx()
                drawLine(ink, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), w, StrokeCap.Round)
                drawLine(ink, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), w, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun MonthArrow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = TickTheme.colors.text, modifier = Modifier.size(20.dp))
    }
}

/** The two arrows of the month, drawn as the icons of the app are (a line, round ends). */
internal object CalendarIcons {
    val Left by lazy { line("month-before", "M15 6l-6 6 6 6") }
    val Right by lazy { line("month-after", "M9 6l6 6-6 6") }

    private fun line(name: String, path: String): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black), // replaced by the tint of Icon()
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
}
