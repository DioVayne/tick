package nl.detussenpartij.tick.core.pickers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.logic.MonthMode
import nl.detussenpartij.tick.logic.RepeatUnit
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * How often a task repeats, as the rhythm menu of the web app (public/repeatpicker.js): "Does not repeat", the quick
 * choices for the day of the reminder, and "Custom…": every so many minutes, hours, days, weeks, months or years, on
 * which weekdays, on the day or the weekday of the month, and until when. A rule the task has already can get
 * another end right in the list. Put it in a [PickerFrame].
 *
 * A quick choice keeps the end of the rule the task has now. The end date and time are picked with [DatePicker] and
 * [TimePicker], in the place of the list or the panel; back goes from there to the page, and from the panel to the
 * list.
 *
 * @param onPick the chosen rule ("FREQ=WEEKLY;BYDAY=MO"), or null for "Does not repeat".
 * @param onCancel Cancel: nothing changes.
 */
@Composable
fun RepeatPicker(state: RepeatPickerState, onPick: (rule: String?) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val texts = LocalRepeatTexts.current
    val words = rememberRepeatText()
    BackHandler(enabled = state.editing != null || state.page == RepeatPage.CUSTOM) { state.back() }
    Column(modifier.fillMaxWidth()) {
        when (state.editing) {
            UntilPart.DATE -> UntilDate(state) {
                state.pickUntilDay(it)
                // In the list an end without a time is saved at once, as the web app does.
                if (state.page == RepeatPage.LIST && !state.timed) onPick(state.ruleWithEnd())
            }
            UntilPart.TIME -> UntilTime(state)
            null -> when (state.page) {
                RepeatPage.LIST -> {
                    Choice(stringResource(texts.none), state.noneOn) { onPick(null) }
                    for (choice in state.choices) Choice(words.rhythm(choice.label, longDays = true), choice.on) { onPick(choice.rule) }
                    Box(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp).height(1.dp).background(TickTheme.colors.line))
                    Choice(stringResource(texts.custom), on = false, muted = true) { state.openCustom() }
                    if (state.current != null) {
                        Until(state, Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                            state.pickUntilDay(null)
                            if (!state.timed) onPick(state.ruleWithEnd())
                        }
                        if (state.untilChanged) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
                                PickerButton(stringResource(texts.done), ButtonLook.Filled, onClick = { onPick(state.ruleWithEnd()) })
                            }
                        }
                    }
                    Choice(stringResource(LocalPickerTexts.current.cancel), on = false, onClick = onCancel)
                }
                RepeatPage.CUSTOM -> Custom(state, words, onPick)
            }
        }
    }
}

/** A line of the list (`.menu-item`): the choice the task has now is bold on a filled line, with a check mark. */
@Composable
private fun Choice(text: String, on: Boolean, muted: Boolean = false, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH)
            .clip(TickTheme.shapes.small)
            .background(if (on) colors.sel else Color.Transparent)
            .selectable(selected = on, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = text,
            style = TickTheme.type.body,
            fontWeight = if (on) FontWeight.SemiBold else null,
            color = if (muted) colors.muted else colors.text,
            modifier = Modifier.weight(1f),
        )
        if (on) Icon(TickIcons.Check, contentDescription = null, tint = colors.text, modifier = Modifier.size(18.dp))
    }
}

/** The "Custom…" panel (`.rp`). */
@Composable
private fun Custom(state: RepeatPickerState, words: RepeatText, onPick: (String?) -> Unit) {
    val texts = LocalRepeatTexts.current
    val colors = TickTheme.colors
    val type = TickTheme.type
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().padding(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(texts.every), style = type.body, color = colors.text)
            NumberField(state.interval, stringResource(texts.count)) { state.typeInterval(it) }
            UnitMenu(state, words)
        }
        if (state.unit == RepeatUnit.WEEK) {
            val weekdays = stringResource(texts.weekdays)
            FlowRow(
                modifier = Modifier.semantics { contentDescription = weekdays },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (day in state.weekStart.days) {
                    val on = day in state.days
                    val name = words.longDay(day)
                    Box(
                        modifier = Modifier
                            .heightIn(min = TOUCH)
                            .widthIn(min = TOUCH)
                            .clip(TickTheme.shapes.small)
                            .background(if (on) colors.accent else tint())
                            .toggleable(value = on, role = Role.Checkbox) {
                                state.toggleDay(day)
                                haptics.performHapticFeedback(if (day in state.days) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                            }
                            .semantics { contentDescription = name }
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(words.shortDay(day), style = type.meta, color = if (on) colors.accentText else colors.text, maxLines = 1)
                    }
                }
            }
        }
        if (state.unit == RepeatUnit.MONTH) {
            val monthlyOn = stringResource(texts.monthlyOn)
            FlowRow(
                modifier = Modifier.semantics { contentDescription = monthlyOn },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MonthChoice(words.onDay(state.monthDay), state.monthMode == MonthMode.DAY) { state.pickMonthMode(MonthMode.DAY) }
                MonthChoice(words.onWeekday(state.monthNth, state.startWeekday), state.monthMode == MonthMode.WEEKDAY) { state.pickMonthMode(MonthMode.WEEKDAY) }
            }
        }
        Until(state)
        FootRow(
            modifier = Modifier.fillMaxWidth(),
            start = { PickerButton(stringResource(texts.none), ButtonLook.Quiet, onClick = { onPick(null) }) },
            end = { PickerButton(stringResource(texts.done), ButtonLook.Filled, onClick = { onPick(state.build()) }) },
        )
    }
}

/** One of the two ways to repeat per month: on the day, or on the weekday of the month. One of them is always on. */
@Composable
private fun MonthChoice(text: String, on: Boolean, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(
        modifier = Modifier
            .heightIn(min = TOUCH)
            .clip(TickTheme.shapes.small)
            .background(if (on) colors.accent else tint())
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TickTheme.type.label, color = if (on) colors.accentText else colors.text, textAlign = TextAlign.Center)
    }
}

/** The number in "every 2 weeks" (`.rp-num`): number keys, the whole number selected so typing replaces it. */
@Composable
private fun NumberField(value: String, label: String, onChange: (String) -> Unit) {
    val colors = TickTheme.colors
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    Box(
        Modifier
            .widthIn(min = 56.dp)
            .heightIn(min = TOUCH)
            .clip(TickTheme.shapes.control)
            .border(1.dp, outline(), TickTheme.shapes.control)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicTextField(
            value = field,
            onValueChange = { next ->
                val digits = next.text.filter { it in '0'..'9' }.take(2)
                field = if (digits == next.text) next else next.copy(text = digits, selection = TextRange(digits.length))
                if (digits != value) onChange(digits)
            },
            modifier = Modifier.widthIn(min = 28.dp, max = 48.dp).semantics { contentDescription = label },
            textStyle = TickTheme.type.body.copy(color = colors.text, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            singleLine = true,
        )
    }
}

/** The unit in "every 2 weeks" (`.rp-unit`): a field that opens the six units, in the singular or the plural by the number. */
@Composable
private fun UnitMenu(state: RepeatPickerState, words: RepeatText) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val label = stringResource(LocalRepeatTexts.current.unit)
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .heightIn(min = TOUCH)
                .clip(TickTheme.shapes.small)
                .background(tint())
                .clickable(role = Role.DropdownList, onClickLabel = label) { open = true }
                .padding(start = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(words.unit(state.unit, state.count), style = type.body, color = colors.text, maxLines = 1)
            Icon(PickerIcons.ChevronRight, contentDescription = null, tint = colors.muted, modifier = Modifier.size(16.dp).rotate(90f))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = colors.card) {
            for (unit in RepeatUnit.entries) {
                DropdownMenuItem(
                    text = { Text(words.unit(unit, state.count), style = type.body, color = colors.text, fontWeight = if (unit == state.unit) FontWeight.SemiBold else null) },
                    onClick = {
                        state.pickUnit(unit)
                        open = false
                    },
                )
            }
        }
    }
}

/**
 * The end of the rule (`.rp-until`): "Until", the date (or "Pick a date" while it keeps repeating) with a cross to
 * take it away ([onClear]), and for a rule per hour or minute the time.
 */
@Composable
private fun Until(state: RepeatPickerState, modifier: Modifier = Modifier, onClear: () -> Unit = { state.pickUntilDay(null) }) {
    val texts = LocalRepeatTexts.current
    val pickers = LocalPickerTexts.current
    val colors = TickTheme.colors
    val type = TickTheme.type
    val language = pickerLanguage()
    val formats = remember(language) { PickerFormats(language) }
    val day = state.untilDay
    val ends = stringResource(texts.ends)
    Column(modifier.fillMaxWidth()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(ends, style = type.meta, color = colors.muted)
            Row(
                modifier = Modifier
                    .heightIn(min = TOUCH)
                    .clip(TickTheme.shapes.control)
                    .border(1.dp, outline(), TickTheme.shapes.control),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .heightIn(min = TOUCH)
                        .clickable(role = Role.Button, onClickLabel = ends) { state.editUntil(UntilPart.DATE) }
                        .padding(start = 12.dp, end = if (day != null) 4.dp else 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (day != null) formats.date(day) else stringResource(pickers.title),
                        style = type.label,
                        color = if (day != null) colors.text else colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (day != null) {
                    val clear = stringResource(pickers.clear) + ": " + ends
                    Box(
                        Modifier.size(TOUCH).clickable(role = Role.Button) { onClear() }.semantics { contentDescription = clear },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(TickIcons.Close, contentDescription = null, tint = colors.muted, modifier = Modifier.size(14.dp))
                    }
                }
            }
            if (state.timed) {
                val time = state.untilTime
                val endsTime = stringResource(texts.endsTime)
                Box(
                    modifier = Modifier
                        .heightIn(min = TOUCH)
                        .clip(TickTheme.shapes.control)
                        .border(1.dp, outline(), TickTheme.shapes.control)
                        .clickable(role = Role.Button) { state.editUntil(UntilPart.TIME) }
                        .semantics { contentDescription = endsTime + (time?.let { ", " + formats.time(it) } ?: "") }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(time?.let(formats::time) ?: "--:--", style = type.label, color = if (time != null) colors.text else colors.muted, maxLines = 1)
                }
            }
        }
        if (day == null) Text(stringResource(texts.endsHint), style = type.small, color = colors.muted, modifier = Modifier.padding(top = 4.dp))
    }
}

/** The end date, in the place of the page: a month that starts at the end there is (or the first day), no day before the first. */
@Composable
private fun UntilDate(state: RepeatPickerState, onPick: (LocalDate?) -> Unit) {
    val texts = LocalRepeatTexts.current
    val pickers = LocalPickerTexts.current
    val picked = state.untilDay
    val date = rememberSaveable(saver = DatePickerState.saver(state.today, state.weekStart, state.firstDay)) {
        DatePickerState(state.today, state.weekStart, picked, YearMonth.from(picked ?: state.firstDay), state.firstDay)
    }
    Text(stringResource(texts.ends), style = TickTheme.type.heading, color = TickTheme.colors.text, modifier = Modifier.padding(bottom = 8.dp))
    DatePicker(date, quick = false, onPick = { onPick(it) })
    FootRow(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        start = { if (picked != null) PickerButton(stringResource(pickers.clear), ButtonLook.Danger, onClick = { onPick(null) }) },
        end = { PickerButton(stringResource(pickers.cancel), ButtonLook.Ghost, onClick = { state.back() }) },
    )
}

/** The end time, in the place of the page; picked as soon as the minutes are tapped or a typed time is taken over. */
@Composable
private fun UntilTime(state: RepeatPickerState) {
    val texts = LocalRepeatTexts.current
    val pickers = LocalPickerTexts.current
    val time = rememberTimePickerState(state.untilTime ?: LocalTime.of(23, 59))
    Text(stringResource(texts.endsTime), style = TickTheme.type.heading, color = TickTheme.colors.text, modifier = Modifier.padding(bottom = 8.dp))
    TimePicker(time) { picked, final -> if (final) state.pickUntilTime(picked) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
        PickerButton(stringResource(pickers.cancel), ButtonLook.Ghost, onClick = { state.back() })
    }
}
