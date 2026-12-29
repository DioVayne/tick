package nl.detussenpartij.tick.feature.reminders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.SettingRow
import nl.detussenpartij.tick.SettingSwitch
import nl.detussenpartij.tick.TimeDialog
import nl.detussenpartij.tick.afterSave
import nl.detussenpartij.tick.clock
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.SettingSpot
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.settings.AccountSettings
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.gateNote
import java.time.LocalTime

/*
 * The daily reminder of overdue tasks, saved on the account and not on this phone (`overdueRow` in public/settingsview.js): on or off, and at what time. It counts
 * for every device of the account.
 */

/**
 * What the rows show.
 *
 * @property time when the reminder comes; null: it is off.
 * @property gate may it be changed now, and if not, why.
 * @property saving a change is on its way.
 */
internal data class OverdueView(val time: LocalTime?, val gate: SettingsGate, val saving: Boolean = false)

/**
 * The rows of the overdue reminder, wired to the account's settings. Nothing on a Tick that does not let the app
 * change settings (an older server): the web app has them there.
 */
@Composable
internal fun OverdueSettings() {
    val context = LocalContext.current
    val settings = LocalRepository.current.settings
    // What is being saved is shown at once, and the row rests until the server answered: a time, or off.
    val saving = rememberErrand("overdue")
    val stored by settings.prefs.collectAsStateWithLifecycle(null)
    val gate by settings.gate.collectAsStateWithLifecycle(null)
    val access by settings.access.collectAsStateWithLifecycle(null)
    val config by LocalRepository.current.serverConfig.collectAsStateWithLifecycle(ServerConfig.NONE)

    // The block "Time" asks too when it is on the screen; the two cost one request.
    LaunchedEffect(access, config) { if (access == SettingsAccess.OK && config.flag(AccountSettings.SERVER_FLAG)) settings.load() }

    // Only on a Tick that says it takes settings from the app, as the blocks "Time" and "Devices".
    if (!config.flag(AccountSettings.SERVER_FLAG)) return
    val prefs = stored ?: return
    val now = gate ?: return
    val next = saving.about as? Pending
    OverdueContent(
        view = OverdueView(if (next != null) next.time else prefs.overdueTime, now, saving = saving.busy),
        onChange = { time ->
            saving.run({ settings.setOverdueTime(time) }, about = Pending(time)) { res, _, _ ->
                Tell.show(context.applicationContext, context.afterSave(res), ok = res is Online.Ok)
            }
        },
    )
}

/** Where the search of Settings opens the time of the reminder. */
internal const val OVERDUE_TIME = "overdue.time"

/**
 * "Overdue tasks at 09:00" for the start screen of Settings; nothing while it is off. A sync does not bring this one,
 * so the line asks for it; until the server ever said, it is unknown, unless this login or this Tick cannot say it.
 */
@Composable
internal fun overdueLine(): SettingsLine {
    val settings = LocalRepository.current.settings
    val prefs by settings.prefs.collectAsStateWithLifecycle(null)
    val access by settings.access.collectAsStateWithLifecycle(null)
    LaunchedEffect(access) { if (access == SettingsAccess.OK) settings.load() }
    if (prefs?.overdueKnown != true) return if (access == null || access == SettingsAccess.OK) SettingsLine.Unknown else SettingsLine.None
    return prefs?.overdueTime?.let { SettingsLine.Says(stringResource(R.string.nat_now_overdue, clock(it))) } ?: SettingsLine.None
}

private class Pending(val time: LocalTime?)

/** The rows without their wiring: drawn from [view] alone, so a test or a screenshot can show every state. */
@Composable
internal fun OverdueContent(view: OverdueView, onChange: (LocalTime?) -> Unit) {
    val open = view.gate == SettingsGate.OPEN && !view.saving
    var asking by rememberSaveable { mutableStateOf(false) }
    // Switched on again: the time it had a moment ago, as the web app keeps it in its field.
    var last by remember { mutableStateOf(view.time ?: AccountSettings.OVERDUE_DEFAULT) }
    LaunchedEffect(view.time) { view.time?.let { last = it } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        SettingSwitch(
            label = stringResource(R.string.set_overdue),
            on = view.time != null,
            note = gateNote(view.gate, stringResource(R.string.set_overdue_note)),
            enabled = open,
        ) { on -> onChange(if (on) last else null) }
        SettingSpot(OVERDUE_TIME) {
            SettingRow(
                label = stringResource(R.string.set_overdue_time),
                value = clock(view.time ?: last),
                note = null,
                enabled = open && view.time != null,
            ) { asking = true }
        }
    }
    if (asking) {
        TimeDialog(stringResource(R.string.set_overdue_time), view.time ?: last, onDismiss = { asking = false }) { time ->
            asking = false
            if (time != view.time) onChange(time)
        }
    }
}
