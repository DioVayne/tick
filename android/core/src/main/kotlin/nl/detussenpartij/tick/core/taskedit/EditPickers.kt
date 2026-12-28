package nl.detussenpartij.tick.core.taskedit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.combine
import nl.detussenpartij.tick.core.agenda.AgendaPicker
import nl.detussenpartij.tick.core.agenda.PicksInAgenda
import nl.detussenpartij.tick.core.agenda.rememberDuring
import nl.detussenpartij.tick.core.data.DayPrefs
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.lists.ListPickerSheet
import nl.detussenpartij.tick.core.pickers.LocalPickerTexts
import nl.detussenpartij.tick.core.pickers.LocalRepeatTexts
import nl.detussenpartij.tick.core.pickers.MENU_EDGE
import nl.detussenpartij.tick.core.pickers.MENU_WINDOW
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.pickers.RepeatPicker
import nl.detussenpartij.tick.core.pickers.WhenPicker
import nl.detussenpartij.tick.core.pickers.isWideWindow
import nl.detussenpartij.tick.core.pickers.rememberRepeatPickerState
import nl.detussenpartij.tick.core.pickers.rememberRepeatText
import nl.detussenpartij.tick.core.pickers.rememberWhenPickerState
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.TaskTimes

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

/** What a picker needs of Tick's settings: its time zone, the first day of the week and the usual time. */
class PickerSettings(val zone: ZoneId, val days: DayPrefs)

/**
 * The settings as the phone has them stored, or null as long as it has not read them. A picker is only made once they
 * are known: they decide what it stands on, so one made with a guess would start over a moment later, and what was
 * picked before the phone was turned would be gone.
 */
@Composable
fun rememberPickerSettings(): PickerSettings? {
    val repo = LocalRepository.current
    val settings by remember(repo) { combine(repo.timeZone, repo.dayPrefs, ::PickerSettings) }.collectAsState(null)
    return settings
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

/**
 * How the timeline writes a moment (as a task row does, in Tick's time zone) and a rhythm.
 *
 * @param during also say in which appointment a reminder falls; not needed where no reminder is drawn.
 */
@Composable
fun rememberTimelineFormats(zone: ZoneId = rememberTickZone(), during: Boolean = true): TimelineFormats {
    val language = LocalConfiguration.current.locales[0].language
    val rhythm = rememberRepeatText()
    val says = if (during) rememberDuring() else null
    return remember(zone, language, rhythm, says) {
        val times = TaskTimes(zone, language)
        TimelineFormats(time = times::full, rhythm = { rule, start -> rhythm.describe(rule, start, zone) }, during = says ?: { null })
    }
}

/**
 * What "Remind me…" opens, everywhere in the app: the week grid with your appointments ([AgendaPicker]) at once, or with
 * that feature switched off the plain picker of a day and a time. [onPick] gets the moment, or null for Clear; the
 * caller closes the sheet. Draw it as the last child of the screen (see [PickerFrame]).
 *
 * @param current the reminder there is now.
 * @param repeats the task repeats: a line on top says that a new time only moves this one time.
 * @param title what stands on top: "Remind me", or "Schedule" in Tidy up.
 */
@Composable
fun RemindSheet(
    current: Instant?,
    onPick: (Instant?) -> Unit,
    onDismiss: () -> Unit,
    repeats: Boolean = false,
    title: String = stringResource(LocalTaskEditTexts.current.remindTitle),
) {
    val note = if (repeats) stringResource(LocalPickerTexts.current.onlyThisTime) else null
    val enabled = LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty()
    if (enabled.any { it is PicksInAgenda }) AgendaPicker(title, current, onPick, onDismiss, note) else PlainRemindSheet(title, current, onPick, onDismiss, note)
}

/**
 * The plain picker: a month and a time.
 *
 * @param quick with the quick days (today, tomorrow, next week) on top; not behind "Other date…", where you came from
 *   the days themselves.
 * @param zone the time zone of the wall clock; null for Tick's own setting.
 */
@Composable
internal fun PlainRemindSheet(
    title: String,
    current: Instant?,
    onPick: (Instant?) -> Unit,
    onDismiss: () -> Unit,
    note: String? = null,
    quick: Boolean = true,
    zone: ZoneId? = null,
) {
    val clock = LocalClock.current
    val settings = rememberPickerSettings()
    val now = remember { Instant.ofEpochMilli(clock()) }
    PickerFrame(title = title, onDismiss = onDismiss) {
        if (settings == null) return@PickerFrame
        val state = rememberWhenPickerState(current, now, zone ?: settings.zone, settings.days.weekStart, settings.days.defaultTime)
        WhenPicker(state, onPick = onPick, onCancel = onDismiss, note = note, quick = quick)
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
    val settings = rememberPickerSettings()
    val now = remember { Instant.ofEpochMilli(clock()) }
    PickerFrame(title = stringResource(LocalRepeatTexts.current.repeat), onDismiss = onDismiss, wide = isWideWindow(MENU_WINDOW), edge = MENU_EDGE) {
        if (settings == null) return@PickerFrame
        val state = rememberRepeatPickerState(current, start ?: now, now, settings.zone, settings.days.weekStart)
        RepeatPicker(state, onPick = onPick, onCancel = onDismiss)
    }
}

/**
 * Choosing the list of a task: THE one place the composer and the detail panel ask for a list. It is the app's list
 * picker ([ListPickerSheet]): every list with its colour, the current one marked, and "New list…" at the bottom, which
 * makes the list and picks it. [onPick] gets the name; the caller closes the chooser. The callers draw it as the last
 * child of their screen, where a sheet belongs.
 */
@Composable
fun ListChooser(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val repo = LocalRepository.current
    val lists by repo.lists.collectAsState(emptyList())
    val names = remember(lists, current) { lists.map { it.name }.let { if (current in it) it else it + current } }
    // A new list is made first; who asked for it hears of it wherever the screen is by then.
    val pick by rememberUpdatedState(onPick)
    val dismiss by rememberUpdatedState(onDismiss)
    val errand = rememberErrand("list-chooser") { { made: String? -> if (made != null) pick(made) else dismiss() } }
    ListPickerSheet(
        names = names,
        current = current,
        onPick = onPick,
        onNew = { name -> errand.run({ repo.createList(name) }) { made, here, _ -> here(made) } },
        onDismiss = onDismiss,
    )
}
