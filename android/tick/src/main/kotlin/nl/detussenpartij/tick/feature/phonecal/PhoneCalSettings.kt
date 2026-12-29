package nl.detussenpartij.tick.feature.phonecal

import android.Manifest
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.AskedRights
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.LegacyPhone.PhoneCalState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.FactRow
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.SwitchRow
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.openAppSettings

/**
 * "Calendars on this phone" in Settings: the row that asks the phone for the calendar (read only), then a switch for
 * each calendar of the phone, and how it stands. A change is kept and sent at once.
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

/** The rows without their wiring: drawn from [state] alone, so a test or a screenshot can show every state. */
@Composable
internal fun PhoneCalSettingsContent(state: PhoneCalState, sending: Boolean, onAllow: () -> Unit, onToggle: (id: String, checked: Boolean) -> Unit) {
    when {
        !state.permitted -> OpenRow(stringResource(R.string.nat_phonecal_button), action = true, onClick = onAllow)
        state.unread -> Unit // the line under it says so
        state.rows.isEmpty() -> FactRow(stringResource(R.string.nat_phonecal_none))
        else -> for (row in state.rows) key(row.id) { SwitchRow(row.name, row.checked, row.account) { onToggle(row.id, it) } }
    }
    // How it stands with all of them together: on their way, sent, or why not.
    val status = if (sending) stringResource(R.string.nat_phonecal_sending) else state.status
    if (status.isNotEmpty()) RowBox {
        Text(status, style = TickTheme.type.meta, color = TickTheme.colors.muted, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}
