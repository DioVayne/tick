package nl.detussenpartij.tick.feature.aiduration

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.taskedit.LocalTimelineScope
import nl.detussenpartij.tick.core.taskedit.PanelCard
import nl.detussenpartij.tick.core.taskedit.PanelHeading
import nl.detussenpartij.tick.core.tasklist.rowInk
import nl.detussenpartij.tick.core.tasklist.rowMetaStyle
import nl.detussenpartij.tick.core.tasklist.touchOfRow
import nl.detussenpartij.tick.logic.TaskDuration
import java.text.DecimalFormatSymbols

/** "45 min", "1 hour", "1.5 hours" (`minutesText`), in the language of the app. */
@Composable
internal fun minutesText(minutes: Int): String {
    val amount = TaskDuration.amount(minutes, DecimalFormatSymbols.getInstance(LocalConfiguration.current.locales[0]).decimalSeparator)
    return stringResource(
        when (amount.unit) {
            TaskDuration.Unit.MINUTES -> R.string.dur_min
            TaskDuration.Unit.HOUR -> R.string.dur_hour
            TaskDuration.Unit.HOURS -> R.string.dur_hours
        },
        amount.number,
    )
}

/** "±45 min" when it is an estimate, else "30 min" (`durationShort`). */
@Composable
private fun short(length: TaskDuration.Length): String = (if (length.estimated) "±" else "") + minutesText(length.minutes)

/** "±45 min · estimated" (`durationLong`). */
@Composable
private fun long(length: TaskDuration.Length): String = if (length.estimated) stringResource(R.string.dur_estimated, short(length)) else minutesText(length.minutes)

private fun length(task: Task) = TaskDuration.of(task.durationMin, task.durationSource)

/** How long the task takes, in its row: quiet text behind the time (`.meta .dur`). */
@Composable
internal fun DurationMark(task: Task) {
    val length = length(task)
    val says = stringResource(R.string.dur_label, long(length))
    Text(
        short(length),
        style = rowMetaStyle(),
        color = rowInk(),
        maxLines = 1,
        modifier = Modifier.touchOfRow().clearAndSetSemantics { contentDescription = says },
    )
}

/** The section "How long" of the detail panel: the length, where it comes from, and the times to tap. */
@Composable
internal fun DurationSection() {
    val scope = LocalTimelineScope.current
    val task = scope.task ?: return
    DurationBlock(length(task), scope.readOnly) { minutes ->
        // Null: let the AI estimate it again. The server works out the source itself; it is for what the phone shows until then.
        scope.putAll(
            mapOf(
                TaskDuration.MINUTES to minutes?.let { JsonPrimitive(it) },
                TaskDuration.SOURCE to minutes?.let { JsonPrimitive(TaskDuration.BY_USER) },
            ),
        )
    }
}

/** [DurationSection] without its wiring. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DurationBlock(length: TaskDuration.Length, readOnly: Boolean, onPick: (Int?) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    PanelHeading(stringResource(R.string.dur_title))
    PanelCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(long(length), style = type.body, fontWeight = FontWeight.SemiBold, color = colors.text)
            Text(
                stringResource(if (length.estimated) R.string.dur_estimated_note else if (length.user) R.string.dur_user_note else R.string.dur_default_note),
                style = type.meta,
                color = colors.muted,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (!readOnly) {
                val group = stringResource(R.string.dur_pick)
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 2.dp).selectableGroup().semantics { contentDescription = group },
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (minutes in TaskDuration.QUICK) Chip(minutesText(minutes), picked = length.user && length.minutes == minutes) { onPick(minutes) }
                }
                if (length.user) {
                    Text(
                        stringResource(R.string.dur_auto),
                        style = type.meta,
                        color = colors.link,
                        modifier = Modifier.clip(TickTheme.shapes.small).clickable(role = Role.Button) { onPick(null) }.heightIn(min = 48.dp).padding(vertical = 14.dp),
                    )
                }
            }
        }
    }
}

/** A time to tap (`.dur-chip`): 36 dp to see, 48 dp to tap. */
@Composable
private fun Chip(text: String, picked: Boolean, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.pill
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(shape).selectable(selected = picked, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .heightIn(min = 36.dp)
                .widthIn(min = 48.dp)
                .clip(shape)
                .background(if (picked) colors.accent.copy(alpha = 0.18f) else Color.Transparent)
                .border(1.dp, if (picked) colors.accent else colors.line, shape)
                .padding(horizontal = 11.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, style = TickTheme.type.label, fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal, color = colors.text, maxLines = 1)
        }
    }
}
