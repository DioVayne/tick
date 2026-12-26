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

/** The first permission the phone's question for [check] is about (for "may the app ask again"). */
private fun permissionOf(check: PhoneCheck): String? = when (check) {
    PhoneCheck.NOTIFICATIONS -> Manifest.permission.POST_NOTIFICATIONS
    PhoneCheck.LOCATION -> Manifest.permission.ACCESS_FINE_LOCATION
    PhoneCheck.LOCATION_ALWAYS -> Manifest.permission.ACCESS_BACKGROUND_LOCATION
    PhoneCheck.ACTIVITY -> Manifest.permission.ACTIVITY_RECOGNITION
    PhoneCheck.CALENDAR -> Manifest.permission.READ_CALENDAR
    PhoneCheck.MICROPHONE -> PhoneChecks.microphonePermission
    else -> null
}

/**
 * How the phone stands now, and the way to ask for one thing.
 *
 * @property facts read again every time the screen comes back (the phone's settings may have changed meanwhile).
 * @property go does what the button of a check does: the phone's question, Tick's explanation first, or the right
 *   screen of the phone's settings.
 */
internal class PhoneAsk(val facts: PhoneFacts, val go: (PhoneCheck) -> Unit)

/**
 * The asking for a screen that lists permissions; it also draws the explanation that comes before a question about
 * the location. [enabled]: the ids of the features that are on. After a change the places are registered at once
 * when location was just given, and the server hears how the phone stands (`DeviceStatus` only sends when that
 * changed).
 */
@Composable
internal fun rememberPhoneAsk(enabled: Set<String>): PhoneAsk {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val on by rememberUpdatedState(enabled)
    var facts by remember { mutableStateOf(PhoneChecks.read(context)) }
    var asked by rememberSaveable { mutableStateOf<PhoneCheck?>(null) }
    var explain by rememberSaveable { mutableStateOf<PhoneCheck?>(null) }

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

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val check = asked
        asked = null
        changed()
        // Refused before: Android does not ask again, so the app's page in the phone's settings.
        val permission = check?.let(::permissionOf)
        if (check != null && permission != null && !PhoneChecks.ok(check, facts) && activity?.shouldShowRequestPermissionRationale(permission) == false) {
            context.openAppSettings(settingsHint(check))
        }
    }

    fun go(check: PhoneCheck) {
        when (val action = PhoneChecks.action(check, facts)) {
            is PhoneAction.Ask -> {
                asked = check
                ask.launch(action.permissions.toTypedArray())
            }
            is PhoneAction.Explain -> explain = if (action.background) PhoneCheck.LOCATION_ALWAYS else PhoneCheck.LOCATION
            PhoneAction.NotificationSettings -> context.openSettings(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
            PhoneAction.ExactAlarmSettings -> {
                if (!context.openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))) {
                    context.openAppSettings(R.string.nat_loc_settings_hint)
                }
            }
            PhoneAction.Battery -> activity?.let { LegacyLocation.askBattery(it) }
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
                asked = check
                ask.launch(
                    if (background) arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            },
            onDismiss = { explain = null },
        )
    }
    return PhoneAsk(facts, ::go)
}
