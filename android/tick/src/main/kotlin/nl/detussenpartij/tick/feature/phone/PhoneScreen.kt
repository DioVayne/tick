package nl.detussenpartij.tick.feature.phone

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.BatteryChoice
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.NoticeCard
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.PhoneCheckRow
import nl.detussenpartij.tick.PhoneChecks
import nl.detussenpartij.tick.PhoneFacts
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.checkTexts
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.design.FactRow
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.RowIcon
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.WarningGroup
import nl.detussenpartij.tick.core.design.WarningRow
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.feature.settings.SettingsPage
import nl.detussenpartij.tick.rememberPhoneAsk

/**
 * What the phone must allow for the features that are on, each with what it is for, how it stands and the button that
 * asks for it. See [PhoneFeature].
 */
@Composable
internal fun PhoneScreen() {
    val ask = rememberPhoneAsk(enabledIds())
    PhoneScreenContent(PhoneChecks.rows(enabledIds(), BuildConfig.PLAY_STORE, ask.facts), onAllow = ask.go)
}

/** The ids of the features that are on now. */
@Composable
private fun enabledIds(): Set<String> = LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty().map { it.id }.toSet()

/** The screen without its wiring: drawn from [checks] alone, so a test or a screenshot can show every state. First what is missing, with the way to allow it. */
@Composable
internal fun PhoneScreenContent(checks: List<PhoneCheckRow>, onAllow: (PhoneCheck) -> Unit) = SettingsPage {
    val (fine, missing) = checks.partition { it.ok }
    if (missing.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        RowHeading(stringResource(R.string.nat_phone_perm_missing))
        WarningGroup {
            missing.forEachIndexed { at, row ->
                val (name, why) = checkTexts(row.check)
                WarningRow(checkIcon(row.check), stringResource(name), stringResource(why), RowButton(stringResource(R.string.nat_phone_perm_allow)) { onAllow(row.check) }, filled = at == 0)
            }
        }
    }
    if (fine.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        RowHeading(stringResource(R.string.nat_phone_perm_ok))
        RowGroup {
            for (row in fine) {
                val (name, why) = checkTexts(row.check)
                FactRow(stringResource(name), stringResource(why), RowIcon.Plain(checkIcon(row.check)))
            }
        }
    }
    InfoLine(stringResource(if (missing.isEmpty()) R.string.nat_phone_perms_ok else R.string.nat_phone_perms_note))
}

private fun checkIcon(check: PhoneCheck): ImageVector = when (check) {
    PhoneCheck.NOTIFICATIONS -> TickIcons.Bell
    PhoneCheck.EXACT_ALARMS -> TickIcons.Clock
    PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS -> TickIcons.Place
    PhoneCheck.ACTIVITY -> TickIcons.Move
    PhoneCheck.CALENDAR -> TickIcons.Calendar
    PhoneCheck.MICROPHONE -> TickIcons.Mic
    PhoneCheck.BATTERY -> TickIcons.Battery
}

/** What the phone does not allow, as the row and the warning in Settings name it ([PhoneChecks.named]); read again when the app comes back. */
private data class Missing(
    /** What does not work now because of it ([PhoneChecks.needed]). */
    val needed: List<PhoneCheck>,
    /** Everything that is not allowed. */
    val all: List<PhoneCheck>,
)

private fun missing(context: Context, enabled: Set<String>, facts: PhoneFacts): Missing {
    val rows = PhoneChecks.rows(enabled, BuildConfig.PLAY_STORE, facts)
    val needed = PhoneChecks.needed(rows, calendars = LegacyPhone.tickedCalendars(context) > 0, batteryLeft = BatteryChoice.left(context))
    return Missing(PhoneChecks.named(needed), PhoneChecks.named(rows.filter { !it.ok }.map { it.check }))
}

/** The second line of the row in Settings: what the phone does not allow yet, or that everything is fine. */
@Composable
internal fun phoneSubtitle(): String {
    val context = LocalContext.current
    val enabled = enabledIds()
    var facts by remember { mutableStateOf(PhoneChecks.read(context)) }
    LifecycleResumeEffect(Unit) {
        facts = PhoneChecks.read(context)
        BatteryChoice.saw(context, facts.battery)
        onPauseOrDispose {}
    }
    val missing = missing(context, enabled, facts)
    return when {
        missing.needed.isNotEmpty() -> missingTitle(missing.needed.size)
        // Not used yet or left as it is on purpose, so nothing is wrong: named all the same.
        missing.all.isNotEmpty() -> stringResource(R.string.nat_feature_needs, names(missing.all))
        else -> stringResource(R.string.nat_phone_perms_all)
    }
}

@Composable
private fun missingTitle(n: Int): String = if (n == 1) stringResource(R.string.nat_phone_missing_one) else stringResource(R.string.nat_phone_missing_many, n.toString())

@Composable
private fun names(checks: List<PhoneCheck>): String = checks.map { stringResource(checkTexts(it).first) }.joinToString(", ")

/**
 * The warning on top of Settings while the phone does not allow something that is switched on and used: one thing with
 * what it is for and the button that asks for it, more things with their names and the way to the list. The battery
 * alone can also be left as it is ([BatteryChoice]).
 */
@Composable
internal fun PhoneNotice() {
    val context = LocalContext.current
    val nav = LocalNavigator.current
    val enabled = enabledIds()
    val ask = rememberPhoneAsk(enabled)
    PhoneNoticeContent(missing(context, enabled, ask.facts).needed, onAllow = ask.go, onLeave = { BatteryChoice.leave(context) }) { nav.open(LegacyPhone.SCREEN) }
}

/** The warning without its wiring; nothing when nothing is [missing]. */
@Composable
internal fun PhoneNoticeContent(missing: List<PhoneCheck>, onAllow: (PhoneCheck) -> Unit, onLeave: () -> Unit, onOpen: () -> Unit) {
    val one = missing.singleOrNull()
    if (one != null) {
        val (name, why) = checkTexts(one)
        val leave = if (one == PhoneCheck.BATTERY) stringResource(R.string.nat_phone_leave) to onLeave else null
        NoticeCard(missingTitle(1), stringResource(name) + ". " + stringResource(why), stringResource(R.string.nat_phone_perm_allow), other = leave) { onAllow(one) }
    } else if (missing.isNotEmpty()) {
        NoticeCard(missingTitle(missing.size), names(missing), stringResource(R.string.nat_phone_open), onClick = onOpen)
    }
}
