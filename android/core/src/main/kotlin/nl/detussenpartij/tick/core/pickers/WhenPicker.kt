package nl.detussenpartij.tick.core.pickers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import nl.detussenpartij.tick.core.design.TickTheme

/**
 * A day and a time together: what "Remind me…" opens, as the date picker of the web app (public/datepicker.js). On
 * top the quick days, then the month; under it the time field, which puts the time grid in the place of the month,
 * and three fixed times; at the bottom what is picked and Clear, Cancel and Done. Put it in a [PickerFrame].
 *
 * @param onPick Done: the picked moment (UTC, read on the wall clock of Tick's time zone); or Clear: null. Clear is
 *   only there when the picker opened with a moment.
 * @param onCancel Cancel: nothing changes.
 * @param note a line of explanation on top (for a repeating task: this only moves this one time).
 * @param quick show the quick days.
 * @param marked days that get a dot in the month, see [DatePicker].
 */
@Composable
fun WhenPicker(
    state: WhenPickerState,
    onPick: (Instant?) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null,
    quick: Boolean = true,
    marked: ((LocalDate) -> Boolean)? = null,
    markedLabel: String? = null,
) {
    val texts = LocalPickerTexts.current
    val colors = TickTheme.colors
    val type = TickTheme.type
    val language = pickerLanguage()
    val formats = remember(language) { PickerFormats(language) }
    val haptics = LocalHapticFeedback.current
    // Back from the time grid is back to the month, not out of the picker.
    BackHandler(enabled = state.timeOpen) { state.openTime(false) }
    Column(modifier.fillMaxWidth()) {
        if (note != null) Text(note, style = type.meta, color = colors.muted, modifier = Modifier.padding(bottom = 10.dp))
        if (quick) QuickDays(state.date, Modifier.padding(bottom = 10.dp)) { state.pickedQuickDay(it) }
        // The time grid stands in the place of the month and takes at least its room, so the picker does not jump.
        var monthHeight by rememberSaveable { mutableIntStateOf(0) }
        if (state.timeOpen) {
            Column(Modifier.fillMaxWidth().heightIn(min = with(LocalDensity.current) { monthHeight.toDp() })) {
                TimePicker(state.time)
                val back = stringResource(texts.backCalendar)
                // The arrow is for the eye; a screen reader says the words.
                PickerButton("‹ $back", ButtonLook.Link, onClick = { state.openTime(false) }, modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = back })
            }
        } else {
            DatePicker(state.date, Modifier.onSizeChanged { monthHeight = it.height }, quick = false, marked = marked, markedLabel = markedLabel)
        }
        TimeField(formats.time(state.time.time), state.timeOpen, Modifier.padding(top = 12.dp)) { state.toggleTime() }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val quickTimes = stringResource(texts.quickTimes)
            Text(stringResource(texts.quick), style = type.small, color = colors.muted, modifier = Modifier.semantics { contentDescription = quickTimes })
            for (time in state.quickTimes) {
                QuickTime(formats.time(time), state.time.time == time) {
                    state.pickQuickTime(time)
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
            }
        }
        FootRow(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            start = {
                Text(
                    text = formats.summary(state.day) + " · " + formats.time(state.time.time),
                    style = type.label,
                    color = colors.muted,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            },
            end = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.hadValue) PickerButton(stringResource(texts.clear), ButtonLook.Danger, onClick = { onPick(null) })
                    PickerButton(stringResource(texts.cancel), ButtonLook.Ghost, onClick = onCancel)
                    PickerButton(stringResource(texts.done), ButtonLook.Filled, onClick = {
                        val at = state.done()
                        if (at != null) onPick(at) else haptics.performHapticFeedback(HapticFeedbackType.Reject)
                    })
                }
            },
        )
    }
}

/** The time field (`.dp-field`): a clock, "Time" over the picked time, and "Change ›"; framed in the accent colour while the grid is open. */
@Composable
private fun TimeField(time: String, open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val texts = LocalPickerTexts.current
    val colors = TickTheme.colors
    val type = TickTheme.type
    val shape = TickTheme.shapes.control
    val change = stringResource(texts.change)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH)
            .clip(shape)
            .background(colors.text.copy(alpha = 0.05f))
            .border(1.dp, if (open) colors.accent else colors.text.copy(alpha = 0.3f), shape)
            .clickable(role = Role.Button, onClickLabel = change, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(PickerIcons.Clock, contentDescription = null, tint = colors.muted, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(texts.time), style = type.tiny, color = colors.muted)
            Text(time, style = type.heading, color = colors.text)
        }
        Text("$change ›", style = type.meta, color = colors.link, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
    }
}

/** A fixed time (`.dp-times button`): a dashed pill, solid in the accent colour when it is the picked time. */
@Composable
private fun QuickTime(time: String, on: Boolean, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.pill
    Row(
        modifier = Modifier
            .heightIn(min = TOUCH)
            .clip(shape)
            .then(if (on) Modifier.border(1.dp, colors.accent, shape) else Modifier.dashedPill(colors.text.copy(alpha = 0.3f)))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { selected = on }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(time, style = TickTheme.type.meta, fontWeight = if (on) FontWeight.SemiBold else null, color = if (on) colors.link else colors.muted, maxLines = 1)
    }
}
