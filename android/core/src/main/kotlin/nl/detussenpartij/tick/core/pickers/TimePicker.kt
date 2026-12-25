package nl.detussenpartij.tick.core.pickers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import nl.detussenpartij.tick.core.design.TickTheme
import java.time.LocalTime

private const val COLUMNS = 6

/** The longest text the field takes: more than any time needs. */
private const val MAX_TYPED = 8

/**
 * A time to pick, as the time picker of the web app (public/timepicker.js): first a grid of the hours, then the
 * minutes of that hour in steps of five; or type it, with the number keys, in any of the ways
 * `TaskCalendar.parseTime` reads ("7", "715", "7.15", "19:15"). The two tabs on top always show what is picked.
 * No window and no buttons of its own: put it in a [PickerFrame], or use [WhenPicker] for a day with a time.
 *
 * @param onChange the time in [state] changed; `final` is true when it is complete (a minute was tapped or a typed
 *   time was taken over) and false after an hour, when the minutes are still to come.
 */
@Composable
fun TimePicker(state: TimePickerState, modifier: Modifier = Modifier, onChange: (time: LocalTime, final: Boolean) -> Unit = { _, _ -> }) {
    val texts = LocalPickerTexts.current
    val colors = TickTheme.colors
    val haptics = LocalHapticFeedback.current
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Tab(stringResource(texts.hour), pad(state.time.hour), state.tab == TimeTab.HOUR) { state.show(TimeTab.HOUR) }
            Text(":", style = TickTheme.type.body.copy(fontSize = BIG, lineHeight = 1.2.em), color = colors.text, modifier = Modifier.padding(bottom = 6.dp).clearAndSetSemantics { })
            Tab(stringResource(texts.minutes), pad(state.time.minute), state.tab == TimeTab.MINUTE) { state.show(TimeTab.MINUTE) }
            Spacer(Modifier.weight(1f))
            PickerButton(stringResource(if (state.tab == TimeTab.TYPE) texts.pickGrid else texts.typeTime), ButtonLook.Link, onClick = { state.toggleType() })
        }
        when (state.tab) {
            TimeTab.HOUR -> Grid(state.hours, COLUMNS, stringResource(texts.hour)) { hour, cell ->
                val name = stringResource(texts.hourNamed, hour)
                Cell(pad(hour), hour == state.time.hour, cell.semantics { contentDescription = name }) {
                    state.pickHour(hour)
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onChange(state.time, false)
                }
            }
            // "07:15" does not fit six times next to each other in large text.
            TimeTab.MINUTE -> Grid(state.minutes, if (LocalDensity.current.fontScale > 1.3f) 4 else COLUMNS, stringResource(texts.minutes)) { minute, cell ->
                Cell(pad(state.time.hour) + ":" + pad(minute), minute == state.time.minute, cell) {
                    state.pickMinute(minute)
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onChange(state.time, true)
                }
            }
            TimeTab.TYPE -> Typed(state) {
                if (state.commit()) onChange(state.time, true) else haptics.performHapticFeedback(HapticFeedbackType.Reject)
            }
        }
    }
}

private val BIG = 26.sp

private fun pad(n: Int): String = n.toString().padStart(2, '0')

/** "Hour" over "07": a tab that shows its part of the time, underlined when its grid is on the screen. */
@Composable
private fun Tab(label: String, value: String, on: Boolean, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val accent = colors.accent
    Column(
        modifier = Modifier
            .heightIn(min = TOUCH)
            .clip(TickTheme.shapes.small)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics(mergeDescendants = true) { selected = on }
            .drawBehind {
                if (on) drawLine(accent, Offset(0f, size.height - 1.5.dp.toPx()), Offset(size.width, size.height - 1.5.dp.toPx()), strokeWidth = 3.dp.toPx())
            }
            .padding(start = 6.dp, end = 6.dp, bottom = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        Text(label, style = TickTheme.type.tiny, color = colors.muted, maxLines = 1)
        Text(value, style = TickTheme.type.body.copy(fontSize = BIG, lineHeight = 1.2.em), fontWeight = FontWeight.Medium, color = colors.text, maxLines = 1)
    }
}

/** [items] in rows of [columns] buttons of the same width. */
@Composable
private fun Grid(items: List<Int>, columns: Int, label: String, cell: @Composable (item: Int, modifier: Modifier) -> Unit) {
    Column(Modifier.fillMaxWidth().semantics { contentDescription = label }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in items.chunked(columns)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (item in row) cell(item, Modifier.weight(1f))
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Cell(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(
        modifier = Modifier
            .heightIn(min = TOUCH)
            .clip(TickTheme.shapes.control)
            .background(if (on) colors.accent else tint())
            .clickable(role = Role.Button, onClick = onClick)
            .then(modifier)
            .semantics { selected = on },
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TickTheme.type.label, color = if (on) colors.accentText else colors.text, maxLines = 1, softWrap = false, textAlign = TextAlign.Center)
    }
}

/** The field to type a time in: number keys, the whole time selected so typing replaces it, Done on the keyboard takes it over. */
@Composable
private fun Typed(state: TimePickerState, onDone: () -> Unit) {
    val texts = LocalPickerTexts.current
    val colors = TickTheme.colors
    val type = TickTheme.type
    val focus = remember { FocusRequester() }
    var field by remember { mutableStateOf(TextFieldValue(state.typed, TextRange(0, state.typed.length))) }
    if (field.text != state.typed) field = TextFieldValue(state.typed, TextRange(state.typed.length))
    LaunchedEffect(Unit) { focus.requestFocus() }
    val label = stringResource(texts.typeTime)
    val invalid = stringResource(texts.timeInvalid)
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH)
                .clip(TickTheme.shapes.control)
                .background(colors.card)
                .border(if (state.invalid) 2.dp else 1.dp, if (state.invalid) colors.danger else colors.line, TickTheme.shapes.control)
                .padding(horizontal = 11.dp, vertical = 9.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (field.text.isEmpty()) Text(stringResource(texts.timePlaceholder), style = type.heading.copy(fontWeight = FontWeight.Normal), color = colors.muted, modifier = Modifier.clearAndSetSemantics { })
            BasicTextField(
                value = field,
                onValueChange = { next ->
                    val text = next.text.filter { it != '\n' }.take(MAX_TYPED)
                    field = if (text == next.text) next else next.copy(text = text, selection = TextRange(text.length))
                    if (text != state.typed) state.type(text)
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics {
                    contentDescription = label
                    if (state.invalid) error(invalid)
                },
                textStyle = type.heading.copy(fontWeight = FontWeight.Normal, color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                singleLine = true,
            )
        }
        if (state.invalid) {
            Text(invalid, style = type.meta, color = colors.danger, modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Assertive })
        }
        Text(stringResource(texts.enterNote), style = type.small, color = colors.muted, modifier = Modifier.padding(top = 6.dp))
    }
}
