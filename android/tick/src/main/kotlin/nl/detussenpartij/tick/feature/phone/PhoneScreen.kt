package nl.detussenpartij.tick.feature.phone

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
import nl.detussenpartij.tick.checkTexts
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.RowIcon
import nl.detussenpartij.tick.core.design.SettingsPage
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.WarningGroup
import nl.detussenpartij.tick.core.design.WarningRow
import nl.detussenpartij.tick.core.feature.LocalSettingsOpen
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.NeededRights
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.PhoneCheckRow
import nl.detussenpartij.tick.PhoneChecks
import nl.detussenpartij.tick.PhoneFacts
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.rememberPhoneAsk
import nl.detussenpartij.tick.rememberPlacesInUse

/** The list of [PhoneRights] as a screen of its own: for the app shortcut, a link and the walk after logging in. */
@Composable
internal fun PhoneScreen() = SettingsPage { PhoneRights() }

/**
 * What the phone must allow for the features that are on, each with what it is for: first what is missing, with the button
 * that asks for it, then what is allowed, where a tap opens the place to change it. See [PhoneFeature].
 */
@Composable
internal fun PhoneRights() {
    val ask = rememberPhoneAsk(enabledIds())
    val nav = LocalNavigator.current
    val open = LocalSettingsOpen.current ?: nav::open
    PhoneRightsContent(PhoneChecks.rows(enabledIds(), BuildConfig.PLAY_STORE, ask.facts), onChange = ask.change, onSteps = { open(Dest.SETTINGS, "battery") }, onAllow = ask.go)
}

/** The ids of the features that are on now. */
@Composable
private fun enabledIds(): Set<String> = LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty().map { it.id }.toSet()

/** The list without its wiring: drawn from [checks] alone, so a test or a screenshot can show every state. [onSteps]: the page about the battery. */
@Composable
internal fun PhoneRightsContent(checks: List<PhoneCheckRow>, onChange: (PhoneCheck) -> Unit, onSteps: () -> Unit, onAllow: (PhoneCheck) -> Unit) {
    val (fine, missing) = checks.partition { it.ok }
    if (missing.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        RowHeading(stringResource(R.string.nat_phone_perm_missing))
        WarningGroup {
            missing.forEachIndexed { at, row ->
                val (name, why) = checkTexts(row.check)
                WarningRow(
                    checkIcon(row.check), stringResource(name), stringResource(why),
                    RowButton(stringResource(NeededRights.button(row.asks)), outside = !row.asks) { onAllow(row.check) },
                    filled = at == 0,
                    // The question alone does not do it on every brand.
                    other = if (row.check == PhoneCheck.BATTERY) RowButton(stringResource(R.string.nat_battery_show), onClick = onSteps) else null,
                )
            }
        }
    }
    if (fine.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        RowHeading(stringResource(R.string.nat_phone_perm_ok))
        RowGroup {
            for (row in fine) {
                val (name, why) = checkTexts(row.check)
                val says = if (row.check == PhoneCheck.EXACT_ALARMS) R.string.nat_phone_perm_exact_ok else why
                OpenRow(stringResource(name), stringResource(says), RowIcon.Plain(checkIcon(row.check))) { onChange(row.check) }
            }
        }
    }
    InfoLine(stringResource(R.string.nat_phone_perms_foot))
}

/** The sign of a permission, here and in the group on top of Settings ([RightsGroup]). */
internal fun checkIcon(check: PhoneCheck): ImageVector = when (check) {
    PhoneCheck.NOTIFICATIONS -> TickIcons.Bell
    PhoneCheck.EXACT_ALARMS -> TickIcons.Clock
    PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS -> TickIcons.Place
    PhoneCheck.ACTIVITY -> TickIcons.Move
    PhoneCheck.CALENDAR -> TickIcons.Calendar
    PhoneCheck.MICROPHONE -> TickIcons.Mic
    PhoneCheck.BATTERY -> TickIcons.Battery
}

/** What the phone does not allow, as Settings names it; read again when the app comes back. */
private data class Missing(
    /** What does not work now because of it ([PhoneChecks.needed]). */
    val needed: List<PhoneCheck>,
    /** Everything that is not allowed ([PhoneChecks.named]). */
    val all: List<PhoneCheck>,
)

@Composable
private fun missing(enabled: Set<String>, facts: PhoneFacts): Missing {
    val needed = PhoneChecks.needed(enabled, facts, placesInUse = rememberPlacesInUse() == true, batteryLeft = BatteryChoice.left(LocalContext.current))
    return Missing(needed, PhoneChecks.named(PhoneChecks.rows(enabled, BuildConfig.PLAY_STORE, facts).filter { !it.ok }.map { it.check }))
}

/** The line on the start screen of Settings: what the phone does not allow yet, or that everything is fine. */
@Composable
internal fun phoneLine(): String {
    val context = LocalContext.current
    val enabled = enabledIds()
    var facts by remember { mutableStateOf(PhoneChecks.read(context)) }
    LifecycleResumeEffect(Unit) {
        facts = PhoneChecks.read(context)
        BatteryChoice.saw(context, facts.battery)
        onPauseOrDispose {}
    }
    val missing = missing(enabled, facts)
    return when {
        // The group on top of the same screen names it already ([RightsGroup]).
        missing.needed.isNotEmpty() -> stringResource(R.string.nat_about_phone)
        // Not used yet or left as it is on purpose, so nothing is wrong: named all the same.
        missing.all.isNotEmpty() -> stringResource(R.string.nat_feature_needs, missing.all.map { stringResource(checkTexts(it).first) }.joinToString(", "))
        else -> stringResource(R.string.nat_phone_perms_all)
    }
}
