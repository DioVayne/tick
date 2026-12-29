package nl.detussenpartij.tick.feature.reminders

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.AskedRights
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.StatusLine
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.MasterAccess
import nl.detussenpartij.tick.core.notify.PushState
import nl.detussenpartij.tick.core.taskedit.LocalEditScope

/** What the Notifications block shows; the screen itself only draws this. */
data class RemindersStatus(
    /** The phone lets Tick show notifications (the app and the reminder channel). */
    val allowed: Boolean,
    /** The phone lets Tick ring on the minute ("Alarms & reminders"). */
    val exact: Boolean,
    val push: PushState,
    /** The answer to the last tap on the test button, as a text resource; null: nothing to say. */
    val said: Int? = null,
    /** The user refused, or the phone blocks Tick's notifications: point to the phone's settings. */
    val blocked: Boolean = false,
)

/** The text for how push from the server stands; null when there is nothing to say: it works. */
fun pushText(state: PushState): Int? = when (state) {
    PushState.ON -> null
    PushState.BUSY -> R.string.reminders_push_busy
    PushState.NOT_CONFIGURED -> R.string.reminders_push_none
    PushState.NOT_IN_BUILD -> R.string.reminders_push_build
    PushState.ERROR -> R.string.reminders_push_error
}

/** What the switch "Use notifications" needs of the phone: the permission (Android 13), and that Tick is not silenced in the phone's settings. */
@Composable
internal fun remindersAccess(): MasterAccess {
    val context = LocalContext.current
    val core = remember(context) { TickCore.get(context) }
    val activity = LocalActivity.current
    // Not the scope of this screen: the plan is finished, also when the screen goes at once.
    val scope = LocalEditScope.current
    var allowed by remember { mutableStateOf(core.reminders.board.allowed()) }

    fun look() {
        val before = allowed
        allowed = core.reminders.board.allowed()
        // A reminder that was waiting for permission shows now.
        if (allowed && !before) scope.launch { core.reminders.replan() }
    }
    LifecycleResumeEffect(Unit) {
        look()
        onPauseOrDispose {}
    }

    fun openSettings() = context.open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    val question = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        look()
        // Refused for good, or switched off in the phone's settings: Android asks nothing any more, only they can change it.
        val again = !granted && activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true
        if (!allowed && !again) openSettings()
    }
    val go = { if (!core.reminders.board.allowed()) question.launch(Manifest.permission.POST_NOTIFICATIONS) else look() }
    return MasterAccess(
        missing = if (allowed) null else stringResource(R.string.nat_notify_refused),
        title = stringResource(R.string.set_notifications),
        why = stringResource(R.string.nat_notify_refused_text),
        allow = go,
        ask = go,
    )
}

/**
 * Notifications in Settings: are they allowed (with a button that turns them on and sends a test notification), do
 * reminders ring on the minute (with a button to the phone's setting when not), and, when that does not work, why
 * this phone gets no notifications straight from the server.
 */
@Composable
fun RemindersSettings() {
    val context = LocalContext.current
    val core = remember(context) { TickCore.get(context) }
    // Not the scope of this screen: the plan is finished, also when the screen goes at once.
    val scope = LocalEditScope.current
    val push by core.push.state.collectAsState()
    var allowed by remember { mutableStateOf(core.reminders.board.allowed()) }
    var exact by remember { mutableStateOf(core.reminders.exact) }
    var said by remember { mutableStateOf<Int?>(null) }
    var blocked by remember { mutableStateOf(false) }

    // Back from the phone's settings: look again, and plan anew (a reminder that was waiting for permission shows now).
    LifecycleResumeEffect(Unit) {
        allowed = core.reminders.board.allowed()
        exact = core.reminders.exact
        if (allowed) blocked = false
        scope.launch { core.reminders.replan() }
        onPauseOrDispose {}
    }

    fun test(turnedOn: Boolean) {
        val shown = core.reminders.showTest(context.getString(R.string.app_name), context.getString(R.string.push_test_body))
        allowed = core.reminders.board.allowed()
        blocked = !shown
        said = if (!shown) null else if (turnedOn) R.string.set_push_on_test else R.string.set_push_test_sent
        if (shown) scope.launch { core.reminders.replan() }
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        AskedRights.answered(context, mapOf(Manifest.permission.POST_NOTIFICATIONS to granted))
        // Granted, but still not shown: the channel is switched off in the phone's settings.
        if (granted) test(turnedOn = true) else {
            blocked = true
            said = null
        }
    }

    RemindersSettingsContent(
        status = RemindersStatus(allowed, exact, push, said, blocked),
        onTest = { if (allowed) test(turnedOn = false) else ask.launch(Manifest.permission.POST_NOTIFICATIONS) },
        onOpenNotificationSettings = { context.open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) },
        onOpenExactSetting = { context.open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))) },
    )
}

/** Opens a screen of the phone's settings; a phone that does not have it opens the app's own settings page. */
private fun Context.open(intent: Intent) {
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
        }
    }
}

/** The block without its wiring: drawn from [status] alone, so a test or a screenshot can show every state. */
@Composable
fun RemindersSettingsContent(
    status: RemindersStatus,
    onTest: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenExactSetting: () -> Unit,
) {
    val spacing = TickTheme.spacing
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.pad)) {
        if (status.allowed) {
            StatusLine(
                ok = true,
                title = stringResource(R.string.nat_notify_on),
                note = if (status.exact) stringResource(R.string.reminders_exact_on) else null,
                action = stringResource(R.string.nat_notify_test) to stringResource(R.string.set_push_test),
                onAction = onTest,
            )
        } else {
            StatusLine(ok = false, title = stringResource(R.string.nat_notify_off), note = if (status.blocked) null else stringResource(R.string.set_push_off_hint))
            BlockButton(stringResource(R.string.set_push_on_and_test), onTest)
        }
        status.said?.let { BlockText(stringResource(it), color = TickTheme.colors.ok, live = true) }
        if (status.blocked) {
            BlockText(stringResource(R.string.set_push_blocked_app), live = true)
            BlockButton(stringResource(R.string.reminders_open_settings), onOpenNotificationSettings)
        }
        if (!status.exact) {
            BlockText(stringResource(R.string.reminders_exact_off))
            BlockButton(stringResource(R.string.reminders_exact_open), onOpenExactSetting)
        }
        pushText(status.push)?.let { BlockText(stringResource(it), quiet = true) }
    }
}
