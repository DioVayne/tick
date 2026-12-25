package nl.detussenpartij.tick.core.pickers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.drop
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickTheme

/** A month always gets the room of six weeks, so what stands under it does not jump when the month changes. */
private const val WEEKS = 6
private val CELL = TOUCH
private val DAY = 40.dp

/** The pager counts months from the one the picker opened on: this many back and as many forward (over 80 years). */
private const val MONTHS_BACK = 1000

/**
 * A month to pick a day in, as the date picker of the web app (public/datepicker.js): the quick days (today,
 * tomorrow, next week), the month with the weekdays above it in the order of the week, today marked and the picked
 * day filled. Swipe or use the arrows for another month. No window, no buttons of its own: put it in a
 * [PickerFrame], or use [WhenPicker] for a day with a time.
 *
 * A tap picks the day in [state] and then calls [onPick]; a day of the month before or after takes the picker along.
 *
 * @param quick show the quick days.
 * @param marked days that get a dot (days with tasks, say); null for none.
 * @param markedLabel what a screen reader adds to a day with a dot.
 * @param onQuick called instead of [onPick] when the day came from a quick button.
 */
@Composable
fun DatePicker(
    state: DatePickerState,
    modifier: Modifier = Modifier,
    quick: Boolean = true,
    marked: ((LocalDate) -> Boolean)? = null,
    markedLabel: String? = null,
    onPick: (LocalDate) -> Unit = {},
    onQuick: (LocalDate) -> Unit = onPick,
) {
    val texts = LocalPickerTexts.current
    val language = pickerLanguage()
    val formats = remember(language) { PickerFormats(language) }
    val haptics = LocalHapticFeedback.current
    Column(modifier.fillMaxWidth()) {
        if (quick) QuickDays(state, Modifier.padding(bottom = 10.dp), onQuick)
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            MonthArrow(PickerIcons.ChevronLeft, stringResource(texts.prev)) { state.shiftMonth(-1) }
            Text(
                text = formats.month(state.month),
                style = TickTheme.type.body,
                fontWeight = FontWeight.SemiBold,
                color = TickTheme.colors.text,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            MonthArrow(PickerIcons.ChevronRight, stringResource(texts.next)) { state.shiftMonth(1) }
        }
        // The names of the columns; a screen reader hears the whole date on each day instead.
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            for (day in state.weekdays) {
                Text(
                    text = formats.weekday(day),
                    style = TickTheme.type.small,
                    color = TickTheme.colors.muted,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                )
            }
        }
        Months(state) { month ->
            MonthGrid(month, state, formats, stringResource(texts.today), marked, markedLabel) { day ->
                if (state.pick(day)) {
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onPick(day)
                }
            }
        }
    }
}

/**
 * The quick days of a date picker (`.dp-quick`): today, tomorrow and next week next to each other. A tap picks the
 * day in [state] and then calls [onPick]. [DatePicker] draws them itself unless it is told not to.
 */
@Composable
internal fun QuickDays(state: DatePickerState, modifier: Modifier = Modifier, onPick: (LocalDate) -> Unit) {
    val texts = LocalPickerTexts.current
    val haptics = LocalHapticFeedback.current
    val pick: (LocalDate) -> Unit = { day ->
        if (state.pick(day)) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            onPick(day)
        }
    }
    // As high as the highest of the three: with large text "Next week" takes two lines.
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        QuickDay(stringResource(texts.today), state.quick.today, state, Modifier.weight(1f).fillMaxHeight(), pick)
        QuickDay(stringResource(texts.tomorrow), state.quick.tomorrow, state, Modifier.weight(1f).fillMaxHeight(), pick)
        QuickDay(stringResource(texts.nextWeek), state.quick.nextWeek, state, Modifier.weight(1f).fillMaxHeight(), pick)
    }
}

/**
 * The months next to each other, one on the screen: a swipe goes to the next or the one before, and when [state]
 * moves to another month (an arrow, a quick day, a day of another month) the pages follow.
 */
@Composable
private fun Months(state: DatePickerState, page: @Composable (YearMonth) -> Unit) {
    val motion = LocalMotion.current
    // The month of the middle page; kept with the pager's own page, so both come back together after a rotation.
    val baseIndex = rememberSaveable { DatePickerState.monthIndex(state.month) }
    val base = remember(baseIndex) { DatePickerState.monthOf(baseIndex) }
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
        modifier = Modifier.fillMaxWidth().height(CELL * WEEKS),
        verticalAlignment = Alignment.Top,
        key = { it },
    ) { index ->
        page(base.plusMonths((index - MONTHS_BACK).toLong()))
    }
}

@Composable
private fun MonthGrid(
    month: YearMonth,
    state: DatePickerState,
    formats: PickerFormats,
    todayText: String,
    marked: ((LocalDate) -> Boolean)?,
    markedLabel: String?,
    onPick: (LocalDate) -> Unit,
) {
    val colors = TickTheme.colors
    val weeks = remember(month, state.weekStart) { state.grid(month) }
    val selected = state.selected
    Column(Modifier.fillMaxWidth()) {
        for (week in weeks) {
            Row(Modifier.fillMaxWidth()) {
                for (cell in week) {
                    val day = cell.day
                    val isSelected = day == selected
                    val isToday = day == state.today
                    val enabled = state.canPick(day)
                    val dot = marked?.invoke(day) == true
                    val label = buildString {
                        append(formats.day(day))
                        if (isToday) append(", ").append(todayText)
                        if (dot && markedLabel != null) append(", ").append(markedLabel)
                    }
                    Box(Modifier.weight(1f).height(CELL), contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier
                                .size(DAY)
                                .clip(CircleShape)
                                .background(if (isSelected) colors.accent else Color.Transparent)
                                .clickable(enabled = enabled, role = Role.Button) { onPick(day) }
                                .semantics {
                                    contentDescription = label
                                    this.selected = isSelected
                                }
                                .alpha(if (!enabled) 0.3f else if (!cell.inMonth && !isSelected) 0.55f else 1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            val color = when {
                                isSelected -> colors.accentText
                                isToday -> colors.link
                                !cell.inMonth || day.isBefore(state.today) -> colors.muted
                                else -> colors.text
                            }
                            Text(
                                text = day.dayOfMonth.toString(),
                                style = TickTheme.type.row,
                                fontWeight = if (isToday) FontWeight.Bold else if (isSelected) FontWeight.SemiBold else null,
                                color = color,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.clearAndSetSemantics { },
                            )
                            if (dot) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(4.dp).clip(CircleShape).background(color))
                        }
                    }
                }
            }
        }
    }
}

/** A quick day: filled quietly, and outlined in the accent colour when it is the picked day (`.dp-quick button`). */
@Composable
private fun QuickDay(text: String, day: LocalDate, state: DatePickerState, modifier: Modifier, onPick: (LocalDate) -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    val on = state.selected == day
    Box(
        modifier = modifier
            .heightIn(min = TOUCH)
            .alpha(if (state.canPick(day)) 1f else 0.4f)
            .clip(shape)
            .background(tint())
            .then(if (on) Modifier.border(1.dp, colors.accent, shape) else Modifier)
            .clickable(enabled = state.canPick(day), role = Role.Button) { onPick(day) }
            .semantics { selected = on }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TickTheme.type.label, color = if (on) colors.link else colors.text, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
private fun MonthArrow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(TOUCH), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(TickTheme.shapes.control)
                .background(tint())
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = TickTheme.colors.text, modifier = Modifier.size(18.dp))
        }
    }
}
