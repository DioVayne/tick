package nl.detussenpartij.tick.feature.reminders

import android.provider.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.NeededRight
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.MasterAccess
import nl.detussenpartij.tick.core.notify.PushState
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.feature.settings.PageRights
import nl.detussenpartij.tick.feature.settings.PageWarning
import nl.detussenpartij.tick.feature.settings.PageWarnings
import nl.detussenpartij.tick.feature.settings.featureOn
import nl.detussenpartij.tick.feature.settings.rememberMaster
import nl.detussenpartij.tick.feature.settings.rememberPageRights
import nl.detussenpartij.tick.feature.settings.warning

/** What the row of the test notification shows; the screen itself only draws this. */
data class RemindersStatus(
    /** Tick's notifications are on, and the phone lets Tick show them. */
    val on: Boolean,
    /** A test was sent just now. */
    val sent: Boolean = false,
    val push: PushState = PushState.ON,
)

/** The text for how push from the server stands; null when there is nothing to say: it works. */
fun pushText(state: PushState): Int? = when (state) {
    PushState.ON -> null
    PushState.BUSY -> R.string.reminders_push_busy
    PushState.NOT_CONFIGURED -> R.string.reminders_push_none
    PushState.NOT_IN_BUILD -> R.string.reminders_push_build
    PushState.ERROR -> R.string.reminders_push_error
}

/** What keeps every notification of the reminders away on this phone; null when they come. */
private fun PageRights.noNotices(): NeededRight? = missing(RemindersFeature.id).firstOrNull { it.check == PhoneCheck.NOTIFICATIONS }

/** What the switch "Use notifications" needs of the phone: the permission (Android 13), and that Tick is not silenced in the phone's settings. */
@Composable
internal fun remindersAccess(): MasterAccess {
    val rights = rememberPageRights()
    val missing = rights.noNotices()
    val go = { if (missing != null) rights.go(missing) }
    return MasterAccess(
        missing = if (missing == null) null else stringResource(R.string.nat_notify_refused),
        title = stringResource(R.string.set_notifications),
        why = stringResource(R.string.nat_notify_refused_text),
        allow = go,
        ask = go,
        opens = missing?.asks == false,
    )
}

/**
 * On top of Notifications, why no reminder comes, or not in time. Two causes with their own words and button: the person
 * switched them off in Tick ("Turn on", which is the switch at the end of the page), or the phone does not allow them.
 * The first goes before the second.
 */
@Composable
internal fun RemindersWarning() {
    if (!featureOn(RemindersFeature.id)) {
        val switch = rememberMaster(RemindersFeature, ask = true) ?: return
        val on = RowButton(stringResource(R.string.geo_wake_button), onClick = switch.onChange)
        return PageWarnings(listOf(PageWarning(TickIcons.Bell, stringResource(R.string.nat_notify_is_off), stringResource(R.string.nat_notify_is_off_do), on)))
    }
    val rights = rememberPageRights()
    PageWarnings(
        rights.missing(RemindersFeature.id).map { right ->
            if (right.check == PhoneCheck.NOTIFICATIONS) {
                val text = if (right.asks) R.string.nat_notify_blocked_ask else R.string.nat_notify_blocked_open
                rights.warning(right, TickIcons.Bell, stringResource(R.string.nat_notify_blocked), stringResource(text))
            } else rights.warning(right, TickIcons.Clock, stringResource(right.title), stringResource(right.text))
        },
    )
}

/**
 * "Send a test notification" in Settings: a tap sends one, and the row says so. It rests while Tick's notifications are
 * off or the phone does not allow them; the switch on this page turns them on. Under it, when that does not work, why
 * this phone gets no notifications straight from the server.
 */
@Composable
fun RemindersSettings() {
    val context = LocalContext.current
    val core = remember(context) { TickCore.get(context) }
    // Not the scope of this screen: the plan is finished, also when the screen goes at once.
    val scope = LocalEditScope.current
    val push by core.push.state.collectAsState()
    val allowed = rememberPageRights().noNotices() == null
    var sent by remember { mutableStateOf(false) }

    // Back from the phone's settings: plan anew (a reminder that was waiting for permission shows now).
    LifecycleResumeEffect(Unit) {
        scope.launch { core.reminders.replan() }
        onPauseOrDispose {}
    }

    RemindersSettingsContent(RemindersStatus(on = featureOn(RemindersFeature.id) && allowed, sent = sent, push = push)) {
        sent = core.reminders.showTest(context.getString(R.string.app_name), context.getString(R.string.push_test_body))
        if (sent) scope.launch { core.reminders.replan() }
    }
}

/** The rows without their wiring: drawn from [status] alone, so a test or a screenshot can show every state. */
@Composable
fun RemindersSettingsContent(status: RemindersStatus, onTest: () -> Unit) {
    val state = if (!status.on) R.string.nat_test_off else if (status.sent) R.string.set_push_test_sent else null
    OpenRow(stringResource(R.string.set_push_test), state?.let { stringResource(it) }, enabled = status.on, action = true, live = true, onClick = onTest)
    if (status.on) pushText(status.push)?.let { RowBox { Text(stringResource(it), style = TickTheme.type.meta, color = TickTheme.colors.muted) } }
}
