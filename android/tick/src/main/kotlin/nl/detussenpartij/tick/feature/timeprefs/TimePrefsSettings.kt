package nl.detussenpartij.tick.feature.timeprefs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalTime
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.TimeDialog
import nl.detussenpartij.tick.afterSave
import nl.detussenpartij.tick.clock
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.ChoiceRow
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.SettingSpot
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.net.WebConfig
import nl.detussenpartij.tick.core.settings.AccountPrefs
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.settings.TimeZones
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.gateValue
import nl.detussenpartij.tick.logic.WeekStart
import nl.detussenpartij.tick.reason

/**
 * What the block shows, without where it comes from.
 *
 * @property prefs the settings as they stand (while one is being saved: with the new value already in).
 * @property gate may they be changed now, and if not, why.
 * @property saving a change is on its way: one at a time, so the server never moves the tasks twice.
 * @property phoneZone the zone this phone is in, for "from this device".
 */
internal data class TimePrefsView(val prefs: AccountPrefs, val gate: SettingsGate, val saving: Boolean = false, val phoneZone: String = TimeZones.ofPhone())

/** What the rows ask for; each is one change on the server. */
internal class TimePrefsActions(
    val onZone: (String) -> Unit = {},
    val onReminderTime: (LocalTime) -> Unit = {},
    val onDayReset: (LocalTime) -> Unit = {},
    val onWeekStart: (WeekStart) -> Unit = {},
)

/** Which of the settings: the time a reminder gets stands with the notifications, the rest with the calendars. */
internal enum class TimePrefsPart { REMINDER, TIME }

/** "Without a time at 09:00", for the start screen of Settings; unknown until the server said how this account has it. */
@Composable
internal fun withoutTimeLine(): SettingsLine {
    val prefs by LocalRepository.current.settings.prefs.collectAsStateWithLifecycle(null)
    val known = prefs?.takeIf { it.timeZone != null } ?: return SettingsLine.Unknown
    return SettingsLine.Says(stringResource(R.string.nat_now_without_time, clock(known.reminderTime)))
}

/** "Week starts on Monday", for the start screen of Settings; unknown until the server said how this account has it. */
@Composable
internal fun weekLine(): SettingsLine {
    val prefs by LocalRepository.current.settings.prefs.collectAsStateWithLifecycle(null)
    val known = prefs?.takeIf { it.timeZone != null } ?: return SettingsLine.Unknown
    return SettingsLine.Says(stringResource(if (known.weekStart == WeekStart.SUN) R.string.nat_now_week_sun else R.string.nat_now_week_mon))
}

/**
 * One [part] of the block "Time" in Settings, wired to the account's settings: it asks the server for them when it appears, shows
 * what the phone has meanwhile, and sends each change at once. A change that did not happen puts the old value back
 * and says why.
 */
@Composable
internal fun TimePrefsSettings(part: TimePrefsPart) {
    val context = LocalContext.current
    val settings = LocalRepository.current.settings
    // A change that is on its way is not lost when Settings closes, and not asked for again on a turned screen. What is
    // being saved is shown at once; the stored settings again when the server has answered.
    val saving = rememberErrand("timeprefs:$part")
    val stored by settings.prefs.collectAsStateWithLifecycle(null)
    val gate by settings.gate.collectAsStateWithLifecycle(null)
    val access by settings.access.collectAsStateWithLifecycle(null)
    fun say(text: String, ok: Boolean = false) = Tell.show(context.applicationContext, text, ok)

    LaunchedEffect(access) {
        if (access != SettingsAccess.OK) return@LaunchedEffect
        val res = settings.load()
        if (res is Online.Refused) say(context.getString(R.string.set_load_failed, context.reason(res.error)))
    }

    // Until the phone's own copy is read nothing is drawn: no rows that change a moment later.
    val prefs = stored ?: return
    val now = gate ?: return
    fun save(next: AccountPrefs, change: suspend () -> Online) {
        saving.run(change, about = next) { res, _, _ -> say(context.afterSave(res), ok = res is Online.Ok) }
    }
    TimePrefsContent(
        part = part,
        view = TimePrefsView(saving.about as? AccountPrefs ?: prefs, now, saving = saving.busy),
        actions = TimePrefsActions(
            onZone = { zone -> save(prefs.copy(timeZone = zone)) { settings.setTimeZone(zone) } },
            onReminderTime = { time -> save(prefs.copy(reminderTime = time)) { settings.setReminderTime(time) } },
            onDayReset = { time -> save(prefs.copy(dayReset = time)) { settings.setDayReset(time) } },
            onWeekStart = { start -> save(prefs.copy(weekStart = start)) { settings.setWeekStart(start) } },
        ),
    )
}

private enum class Asking { ZONE, REMINDER, RESET }

/** The rows without their wiring: drawn from [view] alone, so a test or a screenshot can show every state. */
@Composable
internal fun TimePrefsContent(part: TimePrefsPart, view: TimePrefsView, actions: TimePrefsActions) {
    val prefs = view.prefs
    val open = view.gate == SettingsGate.OPEN && !view.saving
    var asking by rememberSaveable { mutableStateOf<Asking?>(null) }
    when (part) {
        TimePrefsPart.REMINDER -> OpenRow(
            stringResource(R.string.set_reminder_time),
            gateValue(view.gate, stringResource(R.string.nat_time_date_only, clock(prefs.reminderTime))),
            enabled = open,
        ) { asking = Asking.REMINDER }

        TimePrefsPart.TIME -> {
            SettingSpot(TimePrefsFeature.WEEK_START) {
                val days = listOf(WeekStart.MON to stringResource(R.string.set_week_mon), WeekStart.SUN to stringResource(R.string.set_week_sun))
                ChoiceRow(
                    title = stringResource(R.string.set_week_start),
                    options = days,
                    selected = prefs.weekStart,
                    close = stringResource(R.string.dialog_cancel),
                    enabled = open,
                    state = gateValue(view.gate, days.first { it.first == prefs.weekStart }.second),
                ) { day -> if (day != prefs.weekStart) actions.onWeekStart(day) }
            }
            SettingSpot(TimePrefsFeature.DAY_RESET) {
                // "After 04:00" / "Na 04:00 uur".
                val after = listOf(stringResource(R.string.set_day_reset_pre), clock(prefs.dayReset), stringResource(R.string.set_day_reset_post)).filter { it.isNotBlank() }.joinToString(" ")
                OpenRow(stringResource(R.string.set_day_reset), gateValue(view.gate, after), enabled = open) { asking = Asking.RESET }
            }
            SettingSpot(TimePrefsFeature.TIMEZONE) {
                // A zone this phone has never heard of (a new one, or a phone that is behind): the app then goes by its own.
                val foreign = remember(prefs.timeZone) { prefs.timeZone != null && WebConfig.zone(prefs.timeZone) == null }
                val zone = prefs.timeZone ?: stringResource(R.string.nat_set_unknown)
                OpenRow(
                    stringResource(R.string.set_timezone),
                    gateValue(view.gate, zone),
                    warning = if (foreign && open) zone + ". " + stringResource(R.string.nat_timezone_unknown, view.phoneZone) else null,
                    enabled = open,
                ) { asking = Asking.ZONE }
            }
        }
    }

    when (asking) {
        Asking.ZONE -> TickDialog(onDismiss = { asking = null }, title = stringResource(R.string.set_timezone)) {
            ZoneChooser(prefs.timeZone, view.phoneZone, onDismiss = { asking = null }) { zone ->
                asking = null
                if (zone != prefs.timeZone) actions.onZone(zone)
            }
        }
        Asking.REMINDER -> TimeDialog(stringResource(R.string.set_reminder_time), prefs.reminderTime, onDismiss = { asking = null }) { time ->
            asking = null
            if (time != prefs.reminderTime) actions.onReminderTime(time)
        }
        Asking.RESET -> TimeDialog(stringResource(R.string.set_day_reset), prefs.dayReset, stringResource(R.string.set_day_reset_note), onDismiss = { asking = null }) { time ->
            asking = null
            if (time != prefs.dayReset) actions.onDayReset(time)
        }
        null -> Unit
    }
}

/**
 * What is in the window to choose a time zone: on top the one this phone is in ([phoneZone]; that one is also in the
 * list), a field to search by place, the zones that fit (the one that is set is marked, and in view when nothing is
 * typed), and Cancel.
 */
@Composable
internal fun ZoneChooser(current: String?, phoneZone: String, zones: List<String> = remember(current) { TimeZones.all(current) }, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val colors = TickTheme.colors
    var query by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val found = remember(zones, query.text) { TimeZones.search(zones, query.text) }
    // Named, so it is clear what a tap does; not marked as the choice when it is, because the list under it is.
    Column(
        Modifier.fillMaxWidth().clip(TickTheme.shapes.control).clickable(role = Role.Button) { onPick(phoneZone) }.heightIn(min = 48.dp).padding(horizontal = TickTheme.spacing.pad, vertical = TickTheme.spacing.gap),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(R.string.set_timezone_device), style = TickTheme.type.body, fontWeight = FontWeight.Medium, color = colors.link)
        Text(phoneZone, style = TickTheme.type.meta, color = colors.muted)
    }
    TickField(value = query, onValueChange = { query = it }, label = stringResource(R.string.nat_tz_search))
    if (found.isEmpty()) {
        Text(stringResource(R.string.nat_tz_none), style = TickTheme.type.label, color = colors.muted, modifier = Modifier.padding(vertical = TickTheme.spacing.pad))
    } else {
        // A list of its own inside the window, which scrolls itself: at most this high, so the buttons stay in view.
        val list = rememberLazyListState(initialFirstVisibleItemIndex = (zones.indexOf(current) - 2).coerceAtLeast(0))
        LaunchedEffect(query.text) { if (query.text.isNotEmpty()) list.scrollToItem(0) }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), state = list) {
            items(found, key = { it }) { zone ->
                val selected = zone == current
                Row(
                    modifier = Modifier.fillMaxWidth().clip(TickTheme.shapes.control).selectable(selected = selected, role = Role.RadioButton) { onPick(zone) }
                        .heightIn(min = 48.dp).padding(horizontal = TickTheme.spacing.pad, vertical = TickTheme.spacing.gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(zone, style = TickTheme.type.body, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) colors.link else colors.text)
                }
            }
        }
    }
    DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost, onClick = onDismiss)
}
