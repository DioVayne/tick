package nl.detussenpartij.tick

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.core.feature.LocalSettingsOpen
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator

/*
 * Asking the phone for what a feature needs, for every screen that lists it ("What the phone must allow", and the walk past
 * the permissions after logging in): one way of asking, so the two can never differ. Location is never asked without
 * Tick's own explanation first, and a question the phone no longer shows leads to the app's page in its settings.
 */

/** The name of a permission in the list, and for what Tick needs it. */
internal fun checkTexts(check: PhoneCheck): Pair<Int, Int> = when (check) {
    PhoneCheck.NOTIFICATIONS -> R.string.nat_phone_perm_notifications to R.string.nat_phone_perm_notifications_for
    PhoneCheck.EXACT_ALARMS -> R.string.nat_phone_perm_exact to R.string.nat_phone_perm_exact_for
    PhoneCheck.LOCATION -> R.string.nat_phone_perm_location to R.string.nat_phone_perm_location_for
    PhoneCheck.LOCATION_ALWAYS -> R.string.nat_phone_perm_always to R.string.nat_phone_perm_always_for
    PhoneCheck.ACTIVITY -> R.string.nat_phone_perm_activity to R.string.nat_phone_perm_activity_for
    PhoneCheck.CALENDAR -> R.string.nat_phone_perm_calendar to R.string.nat_phone_perm_calendar_for
    PhoneCheck.MICROPHONE -> R.string.nat_phone_perm_microphone to R.string.nat_phone_perm_microphone_for
    PhoneCheck.BATTERY -> R.string.nat_phone_perm_battery to R.string.nat_phone_perm_battery_for
}

/** Where a refused question leads: the hint for the app's page in the phone's settings. */
private fun settingsHint(check: PhoneCheck): Int = when (check) {
    PhoneCheck.LOCATION_ALWAYS -> R.string.nat_loc_settings_hint_background
    PhoneCheck.ACTIVITY -> R.string.nat_road_settings_hint
    PhoneCheck.CALENDAR -> R.string.nat_phonecal_settings_hint
    PhoneCheck.MICROPHONE -> R.string.nat_phone_mic_hint
    else -> R.string.nat_loc_settings_hint
}

/**
 * How the phone stands now, and the way to ask for one thing.
 *
 * @property facts read again every time the screen comes back (the phone's settings may have changed meanwhile).
 * @property go does what the button of a check does: the phone's question, Tick's explanation first, or the right
 *   screen of the phone's settings.
 * @property change opens the place where something that is allowed can be changed ([PhoneChecks.change]).
 */
internal class PhoneAsk(val facts: PhoneFacts, val change: (PhoneCheck) -> Unit, val go: (PhoneCheck) -> Unit)

/**
 * The asking for a screen that lists permissions; it also draws the explanation that comes before a question about
 * the location. [enabled]: the ids of the features that are on. After a change the places are registered at once
 * when location was just given, and the server hears how the phone stands (`DeviceStatus` only sends when that
 * changed).
 */
@Composable
internal fun rememberPhoneAsk(enabled: Set<String>): PhoneAsk {
    val context = LocalContext.current
    val on by rememberUpdatedState(enabled)
    var facts by remember { mutableStateOf(PhoneChecks.read(context)) }

    fun changed() {
        val before = facts
        facts = PhoneChecks.read(context)
        BatteryChoice.saw(context, facts.battery)
        if ("places" in on && PhoneChecks.gainedLocation(before, facts)) LegacyLocation.permissionsChanged(context)
        LegacyPhone.reportStatus()
    }

    LifecycleResumeEffect(Unit) {
        changed()
        onPauseOrDispose {}
    }
    val ask = rememberAsking({ facts }, ::changed)
    return PhoneAsk(facts, change = { check -> ask(check, PhoneChecks.change(check)) }) { check -> ask(check, PhoneChecks.action(check, facts, reminders = "reminders" in on, places = "places" in on)) }
}

/**
 * The way to ask for one thing: does what [PhoneChecks.action] said for it, and draws the explanation that comes first.
 * Keeps what was asked for [AskedRights].
 *
 * @param facts how the phone stands; null: not looked at yet.
 * @param changed a question was answered: look at the phone again.
 */
@Composable
internal fun rememberAsking(facts: () -> PhoneFacts?, changed: () -> Unit): (PhoneCheck, PhoneAction) -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var asked by rememberSaveable { mutableStateOf<PhoneCheck?>(null) }
    var explain by rememberSaveable { mutableStateOf<PhoneCheck?>(null) }
    var explained by rememberSaveable { mutableStateOf(false) } // Android would have liked an explanation: it was going to ask

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        val check = asked
        asked = null
        AskedRights.answered(context, answers)
        changed()
        // Android answered by itself, without a question: it was refused for good before. Then the app's page in the phone's
        // settings. Not for somebody who saw the question and said no just now: the next tap leads there.
        if (check != null && !explained && check in AskedRights.refused(context)) {
            context.openAppSettings(settingsHint(check))
        }
    }

    fun ask(check: PhoneCheck, permissions: List<String>) {
        asked = check
        explained = PhoneChecks.permission(check)?.let { activity?.shouldShowRequestPermissionRationale(it) } == true
        launcher.launch(permissions.toTypedArray())
    }

    // From a page of Settings beside it in a wide window, else as a screen.
    val nav = LocalNavigator.current
    val open = LocalSettingsOpen.current ?: nav::open

    fun go(check: PhoneCheck, action: PhoneAction) {
        when (action) {
            is PhoneAction.Ask -> ask(check, action.permissions)
            is PhoneAction.Explain -> explain = if (action.background) PhoneCheck.LOCATION_ALWAYS else PhoneCheck.LOCATION
            PhoneAction.NotificationSettings -> context.openSettings(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
            is PhoneAction.ChannelSettings -> context.openSettings(
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, action.channel),
            )
            is PhoneAction.AppSettings -> context.openAppSettings(settingsHint(action.check))
            PhoneAction.ExactAlarmSettings -> {
                if (!context.openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))) {
                    context.openAppSettings(R.string.nat_loc_settings_hint)
                }
            }
            PhoneAction.Battery -> activity?.let { LegacyLocation.askBattery(it) }
            PhoneAction.BatteryPage -> open(Dest.SETTINGS, "battery")
            PhoneAction.AppPage -> context.openAppSettings()
        }
    }

    explain?.let { check ->
        val background = check == PhoneCheck.LOCATION_ALWAYS
        ExplainDialog(
            title = stringResource(if (background) R.string.nat_loc_background_title else R.string.nat_pair_loc_title),
            text = stringResource(if (background) R.string.nat_loc_background_text else R.string.nat_pair_loc_text),
            confirm = stringResource(R.string.nat_pair_loc_ok),
            dismiss = stringResource(R.string.nat_pair_loc_later),
            onConfirm = {
                explain = null
                ask(
                    check,
                    if (background) listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    else listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            },
            onDismiss = { explain = null },
        )
    }
    return ::go
}
