package nl.detussenpartij.tick

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * For `Feature.needsLine`: the line under a feature's switch that says which of [checks] the phone does not allow yet
 * ("The phone does not allow this yet: Location."), or null when it allows them all. Where to allow them is "Tick on
 * this phone". Looked at again when the app comes back from the phone's settings.
 */
@Composable
internal fun phoneNeeds(vararg checks: PhoneCheck): String? {
    val context = LocalContext.current
    var facts by remember { mutableStateOf(PhoneChecks.read(context)) }
    LifecycleResumeEffect(Unit) {
        facts = PhoneChecks.read(context)
        onPauseOrDispose {}
    }
    val missing = PhoneNeeds.missing(checks.toList(), facts)
    if (missing.isEmpty()) return null
    val names = missing.map { stringResource(PhoneNeeds.label(it)) }
    return stringResource(R.string.nat_feature_needs, names.joinToString(", "))
}

/** The rule and the words of [phoneNeeds], apart from the screen. */
internal object PhoneNeeds {
    /** Which of [checks] the phone does not allow; "all the time" is not named while location itself is missing. */
    fun missing(checks: List<PhoneCheck>, facts: PhoneFacts): List<PhoneCheck> =
        checks.filter { !PhoneChecks.ok(it, facts) }.let { all -> if (PhoneCheck.LOCATION in all) all - PhoneCheck.LOCATION_ALWAYS else all }

    /** What "What the phone must allow" calls a permission. */
    fun label(check: PhoneCheck): Int = when (check) {
        PhoneCheck.NOTIFICATIONS -> R.string.nat_phone_perm_notifications
        PhoneCheck.EXACT_ALARMS -> R.string.nat_phone_perm_exact
        PhoneCheck.LOCATION -> R.string.nat_phone_perm_location
        PhoneCheck.LOCATION_ALWAYS -> R.string.nat_phone_perm_always
        PhoneCheck.ACTIVITY -> R.string.nat_phone_perm_activity
        PhoneCheck.CALENDAR -> R.string.nat_phone_perm_calendar
        PhoneCheck.MICROPHONE -> R.string.nat_phone_perm_microphone
        PhoneCheck.BATTERY -> R.string.nat_phone_perm_battery
    }
}
