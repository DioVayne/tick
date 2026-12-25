package nl.detussenpartij.tick

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.pickers.TimePicker
import nl.detussenpartij.tick.core.pickers.rememberTimePickerState
import nl.detussenpartij.tick.core.settings.AccountPrefs
import nl.detussenpartij.tick.core.settings.AccountSettings
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.web.rememberRelogin
import java.time.LocalTime

/*
 * The parts the rows of an account setting are made of (the features timeprefs and devices, the overdue reminder in
 * reminders, the celebration, driving mode and Tidy up inside Display, and "log in again" in manager and calendar): a
 * setting with its value, a switch, a choice between a few,
 * the line that says why something cannot be changed, and the window to pick a time. Drawn with the design system of
 * :core, so they follow the theme and the text size.
 *
 * These settings live on the account and are changed on the server (`TickRepository.settings`): only with a
 * connection, and only with a login that may (`SettingsGate`).
 */

/**
 * A setting whose value opens a chooser: its name, a note under it, and the value as what you tap. The whole row is
 * one button, so a screen reader says the name, the value and the note together. [stacked]: the value under the name
 * (a long value, or large text), instead of at the end of the line.
 */
@Composable
internal fun SettingRow(label: String, value: String, note: String?, enabled: Boolean, stacked: Boolean = false, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val chip: @Composable (Modifier) -> Unit = { modifier ->
        Box(
            modifier = modifier.clip(TickTheme.shapes.control).background(colors.sel).heightIn(min = 40.dp).padding(horizontal = sp.block, vertical = sp.pad),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(value, style = type.label, fontWeight = FontWeight.SemiBold, color = if (enabled) colors.text else colors.muted)
        }
    }
    val row = Modifier.fillMaxWidth().clip(TickTheme.shapes.control).clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(vertical = sp.tight)
    if (stacked || LocalDensity.current.fontScale > 1.3f) {
        Column(row, verticalArrangement = Arrangement.spacedBy(sp.gap)) {
            Text(label, style = type.body, color = colors.text)
            chip(Modifier.fillMaxWidth())
            if (note != null) Text(note, style = type.meta, color = colors.muted)
        }
    } else {
        Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sp.block)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(sp.hair)) {
                Text(label, style = type.body, color = colors.text)
                if (note != null) Text(note, style = type.meta, color = colors.muted)
            }
            chip(Modifier)
        }
    }
}

/** A setting that is on or off, with a note under its name. The whole row is the switch. */
@Composable
internal fun SettingSwitch(label: String, on: Boolean, note: String?, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp).padding(vertical = sp.tight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(sp.block),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(sp.hair)) {
            Text(label, style = TickTheme.type.body, color = colors.text)
            if (note != null) Text(note, style = TickTheme.type.meta, color = colors.muted)
        }
        Switch(checked = on, onCheckedChange = null, enabled = enabled)
    }
}

/**
 * A switch under a heading that names it already (a block inside Display): what it does on the left, the switch on
 * the right, the whole row to tap. A screen reader hears [name], on or off, and the note.
 */
@Composable
internal fun NamedSwitch(name: String, on: Boolean, note: String?, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = name }
            .heightIn(min = 56.dp)
            .padding(vertical = sp.tight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(sp.block),
    ) {
        Text(note.orEmpty(), style = TickTheme.type.meta, color = colors.muted, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null, enabled = enabled)
    }
}

/**
 * A switch of the account that stands inside Display under its own heading (driving mode, Tidy up): what the phone
 * has, changed with one `PATCH /api/settings`, and "Saved" or why not afterwards. On a Tick that does not take
 * settings from the app only the line that says where to change it.
 *
 * @param name what a screen reader calls the switch (the heading above it).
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
    val scope = LocalEditScope.current
    val stored by settings.prefs.collectAsStateWithLifecycle(null)
    val gate by settings.gate.collectAsStateWithLifecycle(null)
    val access by settings.access.collectAsStateWithLifecycle(null)
    val config by LocalRepository.current.serverConfig.collectAsStateWithLifecycle(ServerConfig.NONE)
    var pending by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(access, config) { if (access == SettingsAccess.OK && config.flag(AccountSettings.SERVER_FLAG)) settings.load() }
    val prefs = stored ?: return
    val now = gate ?: return
    AccountSwitchContent(
        name = name,
        note = note,
        on = pending ?: read(prefs),
        gate = now,
        saving = pending != null,
        onChange = { want ->
            if (pending == null) {
                pending = want
                scope.launch {
                    val res = save(settings, want)
                    pending = null
                    Toast.makeText(context.applicationContext, context.afterSave(res), Toast.LENGTH_LONG).show()
                    after(want, res)
                }
            }
        },
        onLogin = rememberRelogin(),
    )
}

/** [AccountSwitch] without its wiring: drawn from what it is given, so a test or a screenshot can show every state. */
@Composable
internal fun AccountSwitchContent(name: String, note: String, on: Boolean, gate: SettingsGate, saving: Boolean, onChange: (Boolean) -> Unit, onLogin: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap)) {
        GateNote(gate, onLogin, offline = false)
        // A Tick that keeps its settings for the browser: the line above says so, and there is nothing to switch.
        if (gate != SettingsGate.WEB_ONLY) NamedSwitch(name, on, gateNote(gate, note), enabled = gate == SettingsGate.OPEN && !saving, onChange = onChange)
    }
}

/**
 * A setting that is one of a few: its name, then the choices next to each other (under each other in large text),
 * the chosen one filled. [chosen] is the index in [choices].
 */
@Composable
internal fun SettingChoice(label: String, choices: List<String>, chosen: Int, note: String?, enabled: Boolean, onChoose: (Int) -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    Column(Modifier.fillMaxWidth().padding(vertical = sp.tight), verticalArrangement = Arrangement.spacedBy(sp.gap)) {
        Text(label, style = TickTheme.type.body, color = colors.text)
        val one: @Composable (Int, Modifier) -> Unit = { i, modifier ->
            val selected = i == chosen
            Text(
                text = choices[i],
                style = TickTheme.type.label,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) colors.accentText else if (enabled) colors.text else colors.muted,
                textAlign = TextAlign.Center,
                modifier = modifier
                    .clip(TickTheme.shapes.control)
                    .background(if (selected) colors.accent.copy(alpha = if (enabled) 1f else 0.5f) else colors.sel)
                    .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) { if (!selected) onChoose(i) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = sp.pad, vertical = 14.dp),
            )
        }
        if (LocalDensity.current.fontScale > 1.3f) {
            Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(sp.gap)) {
                for (i in choices.indices) one(i, Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(sp.pad)) {
                for (i in choices.indices) one(i, Modifier.weight(1f))
            }
        }
        if (note != null) Text(note, style = TickTheme.type.meta, color = colors.muted)
    }
}

/**
 * Why the settings of the account cannot be changed here and now, in one line, with the way out where there is one;
 * nothing when they can. An older login gets the "log in again" of the web pages ([onLogin]: `rememberRelogin`).
 * [offline] false leaves the line for "no connection" out, for a block whose rows say that themselves.
 */
@Composable
internal fun GateNote(gate: SettingsGate, onLogin: () -> Unit, offline: Boolean = true) {
    when (gate) {
        SettingsGate.OPEN -> Unit
        SettingsGate.OFFLINE -> if (offline) BlockText(stringResource(R.string.set_online_only), quiet = true, live = true)
        SettingsGate.WEB_ONLY -> BlockText(stringResource(R.string.nat_web_only), quiet = true)
        SettingsGate.NEEDS_LOGIN -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap)) {
            BlockText(stringResource(R.string.nat_set_relogin))
            BlockText(stringResource(R.string.nat_web_relogin_note), quiet = true)
            BlockButton(stringResource(R.string.nat_web_relogin_button), onLogin)
        }
    }
}

/**
 * The note of a row: its own explanation, or "can only be changed while online" when there is no connection
 * (`homeNote` in public/settingsview.js).
 */
@Composable
internal fun gateNote(gate: SettingsGate, note: String?): String? = if (gate == SettingsGate.OFFLINE) stringResource(R.string.set_online_only) else note

/** The window to pick a time for a setting called [title]: the app's own time picker, closed by a time or by Cancel. */
@Composable
internal fun TimeDialog(title: String, time: LocalTime, onDismiss: () -> Unit, onPick: (LocalTime) -> Unit) {
    TickDialog(onDismiss = onDismiss, title = title) { TimeChooser(time, onDismiss, onPick) }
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
        else getString(R.string.set_save_failed, res.message?.takeIf { it.isNotBlank() } ?: res.key.orEmpty())
}
