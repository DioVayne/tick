package nl.detussenpartij.tick.core.taskedit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.data.DayPrefs
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.pickers.LocalPickerTexts
import nl.detussenpartij.tick.core.pickers.LocalRepeatTexts
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.pickers.RepeatPicker
import nl.detussenpartij.tick.core.pickers.WhenPicker
import nl.detussenpartij.tick.core.pickers.rememberRepeatPickerState
import nl.detussenpartij.tick.core.pickers.rememberRepeatText
import nl.detussenpartij.tick.core.pickers.rememberWhenPickerState
import nl.detussenpartij.tick.core.tasklist.ListColors
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import java.time.Instant
import java.time.ZoneId

/** Tick's time zone setting as the phone has it now; the phone's own zone until the server said. */
@Composable
fun rememberTickZone(): ZoneId {
    val repo = LocalRepository.current
    val zone by repo.timeZone.collectAsState(ZoneId.systemDefault())
    return zone
}

/** The week start and the default time of the server's settings. */
@Composable
fun rememberDayPrefs(): DayPrefs {
    val repo = LocalRepository.current
    val prefs by repo.dayPrefs.collectAsState(DayPrefs())
    return prefs
}

/** The words of the timeline in the language of the screen. */
@Composable
fun rememberTimelineText(): TimelineText {
    val texts = LocalTaskEditTexts.current
    val resources = LocalResources.current
    return remember(texts, resources) {
        TimelineText(texts) { id, args -> if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args) }
    }
}

/** How the timeline writes a moment (as a task row does, in Tick's time zone) and a rhythm. */
@Composable
fun rememberTimelineFormats(zone: ZoneId = rememberTickZone()): TimelineFormats {
    val language = LocalConfiguration.current.locales[0].language
    val rhythm = rememberRepeatText()
    return remember(zone, language, rhythm) {
        val times = TaskTimes(zone, language)
        TimelineFormats(time = times::full, rhythm = { rule, start -> rhythm.describe(rule, start, zone) })
    }
}

/**
 * The picker behind "Remind me…": a day and a time. [onPick] gets the moment, or null for Clear; the caller closes
 * the sheet. Draw it as the last child of the screen (see [PickerFrame]).
 *
 * @param current the reminder there is now.
 * @param repeats the task repeats: a line on top says that a new time only moves this one time.
 */
@Composable
fun RemindSheet(current: Instant?, onPick: (Instant?) -> Unit, onDismiss: () -> Unit, repeats: Boolean = false) {
    val clock = LocalClock.current
    val zone = rememberTickZone()
    val prefs = rememberDayPrefs()
    val now = remember { Instant.ofEpochMilli(clock()) }
    val state = rememberWhenPickerState(current, now, zone, prefs.weekStart, prefs.defaultTime)
    PickerFrame(title = stringResource(LocalTaskEditTexts.current.remindTitle), onDismiss = onDismiss) {
        WhenPicker(state, onPick = onPick, onCancel = onDismiss, note = if (repeats) stringResource(LocalPickerTexts.current.onlyThisTime) else null)
    }
}

/**
 * The picker behind "Repeat". [onPick] gets the rule, or null for "Does not repeat"; the caller closes the sheet.
 *
 * @param start where the rhythm starts: the reminder of the task (or the start of the rhythm it has); now when there
 *   is none, as the web app does.
 */
@Composable
fun RepeatSheet(current: String?, start: Instant?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    val clock = LocalClock.current
    val zone = rememberTickZone()
    val prefs = rememberDayPrefs()
    val now = remember { Instant.ofEpochMilli(clock()) }
    val state = rememberRepeatPickerState(current, start ?: now, now, zone, prefs.weekStart)
    PickerFrame(title = stringResource(LocalRepeatTexts.current.repeat), onDismiss = onDismiss) {
        RepeatPicker(state, onPick = onPick, onCancel = onDismiss)
    }
}

/**
 * Choosing the list of a task: THE one place the composer and the detail panel ask for a list. It shows the lists
 * there are, the current one marked; [onPick] gets the name that was tapped and the caller closes the chooser.
 *
 * To put another list picker here (one that can also make a new list), replace the body of this function; the
 * callers draw it as the last child of their screen, where a sheet belongs.
 */
@Composable
fun ListChooser(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val repo = LocalRepository.current
    val lists by repo.lists.collectAsState(emptyList())
    val names = remember(lists, current) { lists.map { it.name }.let { if (current in it) it else it + current } }
    val listColors = remember(names) { ListColors.map(names) }
    PickerFrame(title = stringResource(LocalTaskEditTexts.current.pickList), onDismiss = onDismiss) {
        Text(stringResource(LocalTaskEditTexts.current.pickList), style = type.label, color = colors.muted, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
        for (name in names) {
            val on = name == current
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(TickTheme.shapes.control)
                    .clickable(role = Role.RadioButton) { onPick(name) }
                    .semantics { selected = on }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(listColors[name]?.let { Color(it) } ?: colors.muted))
                Text(
                    name,
                    style = type.row,
                    color = colors.text,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
                if (on) Icon(TickIcons.Check, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
            }
        }
    }
}
