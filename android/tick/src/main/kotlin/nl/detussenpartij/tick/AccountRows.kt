package nl.detussenpartij.tick

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalTime
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.PillButton
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.SwitchRow
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.pickers.TimePicker
import nl.detussenpartij.tick.core.pickers.rememberTimePickerState
import nl.detussenpartij.tick.core.settings.AccountPrefs
import nl.detussenpartij.tick.core.settings.AccountSettings
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.web.rememberRelogin

/*
 * What the rows of a setting of the account share (Tidy up, driving mode, the party of a tick, the times): the switch
 * that is changed on the server, what a row says while it cannot be changed, and the window to pick a time.
 *
 * These settings live on the account and are changed on the server (`TickRepository.settings`): only with a
 * connection, and only with a login that may (`SettingsGate`).
 */

/**
 * A switch of the account (driving mode): what the phone has, changed with one `PATCH /api/settings`, and
 * "Saved" or why not afterwards. On a Tick that does not take settings from the app only its name.
 *
 * @param read the value in the settings as the phone has them.
 * @param save sends the change; [after] hears how it went (the answer of the server and what was asked).
 */
@Composable
internal fun AccountSwitch(
    name: String,
    note: String,
    read: (AccountPrefs) -> Boolean,
    save: suspend (AccountSettings, Boolean) -> Online,
    after: (Boolean, Online) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val settings = LocalRepository.current.settings
    // What is being saved is shown at once, and the switch rests until the server answered.
    val saving = rememberErrand("switch:$name")
    val (prefs, now) = rememberAccountPrefs() ?: return
    AccountSwitchContent(
        name = name,
        note = note,
        on = saving.about as? Boolean ?: read(prefs),
        gate = now,
        saving = saving.busy,
        onChange = { want ->
            saving.run({ save(settings, want) }, about = want) { res, _, _ ->
                Tell.show(context.applicationContext, context.afterSave(res), ok = res is Online.Ok)
                after(want, res)
            }
        },
    )
}

/** The settings of the account as the phone has them, asked anew when that can be, and whether they can be changed now. Null until they are read. */
@Composable
internal fun rememberAccountPrefs(): Pair<AccountPrefs, SettingsGate>? {
    val repo = LocalRepository.current
    val settings = repo.settings
    val stored by settings.prefs.collectAsStateWithLifecycle(null)
    val gate by settings.gate.collectAsStateWithLifecycle(null)
    val access by settings.access.collectAsStateWithLifecycle(null)
    val config by repo.serverConfig.collectAsStateWithLifecycle(ServerConfig.NONE)
    LaunchedEffect(access, config) { if (access == SettingsAccess.OK && config.flag(AccountSettings.SERVER_FLAG)) settings.load() }
    return (stored ?: return null) to (gate ?: return null)
}

/** [AccountSwitch] without its wiring: drawn from what it is given, so a test or a screenshot can show every state. */
@Composable
internal fun AccountSwitchContent(name: String, note: String, on: Boolean, gate: SettingsGate, saving: Boolean, onChange: (Boolean) -> Unit) {
    // A Tick that keeps its settings for the browser: the page says that above the row, and there is nothing to switch.
    if (gate == SettingsGate.WEB_ONLY) OpenRow(name, note, enabled = false) { }
    else SwitchRow(name, on, gateNote(gate, note), enabled = gate == SettingsGate.OPEN && !saving, onChange = onChange)
}

/** The second line of a row that says what it is for: [note], or without a connection that it can only be changed online. */
@Composable
internal fun gateNote(gate: SettingsGate, note: String?): String? = if (gate == SettingsGate.OFFLINE) stringResource(R.string.set_online_only) else note

/**
 * The second line of a row that says how the setting stands: [value], without a connection with "can only be changed
 * online" behind it. Null on a Tick that keeps its settings for the browser: the app does not know the value there.
 */
@Composable
internal fun gateValue(gate: SettingsGate, value: String): String? = when (gate) {
    SettingsGate.WEB_ONLY -> null
    SettingsGate.OFFLINE -> value + " · " + stringResource(R.string.set_online_only)
    else -> value
}

/**
 * The older login that cannot change the settings of the account, on a screen outside Settings: why not, and the "log
 * in again" of the web pages ([onLogin]: `rememberRelogin`). Settings itself says it above the rows (`AccountNote`).
 */
@Composable
internal fun LoginNote(onLogin: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap)) {
        Text(stringResource(R.string.nat_set_relogin), style = TickTheme.type.label, color = TickTheme.colors.text)
        Text(stringResource(R.string.nat_web_relogin_note), style = TickTheme.type.meta, color = TickTheme.colors.muted)
        PillButton(RowButton(stringResource(R.string.nat_web_relogin_button), onClick = onLogin))
    }
}

/** The window to pick a time for a setting called [title], with what the time does ([note]): the app's own time picker, closed by a time or by Cancel. */
@Composable
internal fun TimeDialog(title: String, time: LocalTime, note: String? = null, onDismiss: () -> Unit, onPick: (LocalTime) -> Unit) {
    TickDialog(onDismiss = onDismiss, title = title, text = note) { TimeChooser(time, onDismiss, onPick) }
}

/** What is in [TimeDialog], without the window. */
@Composable
internal fun TimeChooser(time: LocalTime, onDismiss: () -> Unit, onPick: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(time)
    TimePicker(state) { picked, final -> if (final) onPick(picked) }
    DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost, onClick = onDismiss)
}

/** "07:05": a time of the day as the app writes it everywhere (the 24-hour clock). */
internal fun clock(time: LocalTime): String = time.hour.toString().padStart(2, '0') + ":" + time.minute.toString().padStart(2, '0')

/**
 * What the app says after a change of an account setting: "Saved", or why it did not happen. A Tick that takes
 * settings from the web app only (an older server refuses the app's key) gets its own plain sentence.
 */
internal fun Context.afterSave(res: Online): String = when (res) {
    is Online.Ok -> getString(R.string.set_saved)
    Online.Offline -> getString(R.string.set_save_failed, getString(R.string.set_online_only))
    is Online.Refused ->
        if (res.key == "err.forbidden") getString(R.string.nat_web_only)
        else getString(R.string.set_save_failed, reason(res.error))
}
