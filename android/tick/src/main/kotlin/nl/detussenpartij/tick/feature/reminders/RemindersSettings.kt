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
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.MasterAccess
import nl.detussenpartij.tick.core.notify.PushState
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.feature.settings.featureOn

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
    var allowed by remember { mutableStateOf(core.reminders.board.allowed()) }
    var sent by remember { mutableStateOf(false) }

    // Back from the phone's settings: look again, and plan anew (a reminder that was waiting for permission shows now).
    LifecycleResumeEffect(Unit) {
        allowed = core.reminders.board.allowed()
        scope.launch { core.reminders.replan() }
        onPauseOrDispose {}
    }

    RemindersSettingsContent(RemindersStatus(on = featureOn(RemindersFeature.id) && allowed, sent = sent, push = push)) {
        sent = core.reminders.showTest(context.getString(R.string.app_name), context.getString(R.string.push_test_body))
        allowed = core.reminders.board.allowed()
        if (sent) scope.launch { core.reminders.replan() }
    }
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

/** The rows without their wiring: drawn from [status] alone, so a test or a screenshot can show every state. */
@Composable
fun RemindersSettingsContent(status: RemindersStatus, onTest: () -> Unit) {
    val state = if (!status.on) R.string.nat_test_off else if (status.sent) R.string.set_push_test_sent else null
    OpenRow(stringResource(R.string.set_push_test), state?.let { stringResource(it) }, enabled = status.on, action = true, live = true, onClick = onTest)
    if (status.on) pushText(status.push)?.let { RowBox { Text(stringResource(it), style = TickTheme.type.meta, color = TickTheme.colors.muted) } }
}
