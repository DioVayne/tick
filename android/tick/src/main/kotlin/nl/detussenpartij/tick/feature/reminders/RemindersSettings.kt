package nl.detussenpartij.tick.feature.reminders

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.notify.PushState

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

/** The text for how push from the server stands. */
fun pushText(state: PushState): Int = when (state) {
    PushState.ON -> R.string.reminders_push_on
    PushState.BUSY -> R.string.reminders_push_busy
    PushState.NOT_CONFIGURED -> R.string.reminders_push_none
    PushState.NOT_IN_BUILD -> R.string.reminders_push_build
    PushState.ERROR -> R.string.reminders_push_error
}

/**
 * The Notifications block in Settings: are notifications allowed (with a button that turns them on and sends a test
 * notification), do reminders ring on the minute (with a button to the phone's setting when not), and does this
 * phone get notifications straight from the server.
 */
@Composable
fun RemindersSettings() {
    val context = LocalContext.current
    val core = remember(context) { TickCore.get(context) }
    val scope = rememberCoroutineScope()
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
    // Q-95, milestone 6A (added by the builder of the account's settings): the daily reminder of overdue tasks, which
    // lives on the account. Everything of it is in OverdueSettings.kt.
    OverdueSettings()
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
        if (!status.allowed && !status.blocked) Hint(stringResource(R.string.set_push_off_hint))
        Button(stringResource(if (status.allowed) R.string.set_push_test else R.string.set_push_on_and_test), onTest)
        status.said?.let { Hint(stringResource(it), color = TickTheme.colors.ok, live = true) }
        if (status.blocked) {
            Hint(stringResource(R.string.set_push_blocked_app), live = true)
            Button(stringResource(R.string.reminders_open_settings), onOpenNotificationSettings)
        }

        Hint(stringResource(if (status.exact) R.string.reminders_exact_on else R.string.reminders_exact_off))
        if (!status.exact) Button(stringResource(R.string.reminders_exact_open), onOpenExactSetting)

        Hint(stringResource(pushText(status.push)))
    }
}

@Composable
private fun Hint(text: String, color: Color = TickTheme.colors.muted, live: Boolean = false) {
    Text(
        text = text,
        style = TickTheme.type.label,
        color = color,
        modifier = if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
    )
}

@Composable
private fun Button(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = TickTheme.spacing.touch)
            .clip(TickTheme.shapes.control)
            .background(TickTheme.colors.fill)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = TickTheme.spacing.block, vertical = TickTheme.spacing.pad),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TickTheme.type.body, color = TickTheme.colors.text)
    }
}
