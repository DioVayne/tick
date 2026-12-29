package nl.detussenpartij.tick.feature.phonecal

import android.Manifest
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.AskedRights
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.LegacyPhone.PhoneCalRow
import nl.detussenpartij.tick.LegacyPhone.PhoneCalState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.openAppSettings

/**
 * The block "Calendars on this phone" in Settings: what it is, the button that asks the phone for the calendar (read
 * only), then the calendars of the phone with a tick each, and how it stands. A tick is kept and sent at once.
 */
@Composable
internal fun PhoneCalSettings() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val lasting = LocalEditScope.current
    val calendars = LocalRepository.current.calendars
    var state by remember { mutableStateOf<PhoneCalState?>(null) }
    val sending = Sending.busy(lasting.coroutineContext[SessionMark])

    fun reload() {
        scope.launch { state = LegacyPhone.phoneCalState(context) }
    }

    // Back on the screen (also from the phone's settings, perhaps with the permission): look again.
    LifecycleResumeEffect(Unit) {
        reload()
        onPauseOrDispose {}
    }

    // Sent, by this screen or by the one from before the phone was turned: how it went.
    if (sending) DisposableEffect(Unit) { onDispose { reload() } }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        AskedRights.answered(context, mapOf(Manifest.permission.READ_CALENDAR to granted))
        // Refused before: Android does not ask again, so the app's page in the phone's settings.
        if (!granted && activity?.shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR) == false) {
            context.openAppSettings(R.string.nat_phonecal_settings_hint)
        }
        LegacyPhone.phoneCalPermissionAnswered(context)
        reload()
    }

    val now = state ?: return
    PhoneCalSettingsContent(
        state = now,
        sending = sending,
        onAllow = { ask.launch(Manifest.permission.READ_CALENDAR) },
        onToggle = { id, checked ->
            // Not the scope of this screen: a tick is sent, also when the phone is turned or the screen is left at once.
            lasting.launch {
                if (!LegacyPhone.togglePhoneCal(context, id, checked)) {
                    Tell.show(context.applicationContext, context.getString(R.string.nat_phonecal_too_many, LegacyPhone.MAX_PHONE_CALS.toString()))
                    return@launch
                }
                // The tick shows at once; the line under the list says it is on its way.
                val mark = currentCoroutineContext()[SessionMark]
                Sending.start(mark)
                try {
                    state = LegacyPhone.phoneCalState(context)
                    LegacyPhone.sendPhoneCals(context)
                } finally {
                    Sending.end(mark)
                }
                // What the rest of the app says about the linked calendars follows.
                lasting.launch { calendars.refresh(renew = false) }
            }
        },
    )
}

/**
 * How many ticks are on their way to the server, per login: also for a screen that is drawn again meanwhile, and not
 * for who logs in next. Main thread only.
 */
internal object Sending {
    private val counts = mutableStateMapOf<SessionMark, Int>()

    fun busy(mark: SessionMark?): Boolean = (mark ?: SessionMark.NOBODY) in counts

    fun start(mark: SessionMark?) {
        val of = mark ?: SessionMark.NOBODY
        counts[of] = (counts[of] ?: 0) + 1
    }

    fun end(mark: SessionMark?) {
        val of = mark ?: SessionMark.NOBODY
        val left = (counts[of] ?: 0) - 1
        if (left > 0) counts[of] = left else counts.remove(of)
    }
}

/** The block without its wiring: drawn from [state] alone, so a test or a screenshot can show every state. */
@Composable
internal fun PhoneCalSettingsContent(state: PhoneCalState, sending: Boolean, onAllow: () -> Unit, onToggle: (id: String, checked: Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        BlockText(stringResource(R.string.nat_phonecal_help), quiet = true)
        when {
            !state.permitted -> BlockButton(stringResource(R.string.nat_phonecal_button), onAllow)
            state.unread -> Unit // the line under it says so
            state.rows.isEmpty() -> BlockText(stringResource(R.string.nat_phonecal_none))
            else -> Column(Modifier.fillMaxWidth()) {
                for (row in state.rows) CalendarRow(row) { onToggle(row.id, it) }
            }
        }
        val status = if (sending) stringResource(R.string.nat_phonecal_sending) else state.status
        if (status.isNotEmpty()) BlockText(status, live = true)
    }
}

/** One calendar of the phone: a tick box and its name (with the account it belongs to). The whole line is the target. */
@Composable
private fun CalendarRow(row: PhoneCalRow, onChange: (Boolean) -> Unit) {
    val colors = TickTheme.colors
    Row(
        // The padding keeps a name of two or three lines (large text) off the rows around it.
        modifier = Modifier.fillMaxWidth().toggleable(value = row.checked, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp).padding(vertical = TickTheme.spacing.tight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad),
    ) {
        Checkbox(
            checked = row.checked,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = colors.muted, checkmarkColor = colors.accentText),
        )
        Text(row.label, style = TickTheme.type.body, color = colors.text, modifier = Modifier.weight(1f))
    }
}
