package nl.detussenpartij.tick.feature.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.BatteryChoice
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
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
import nl.detussenpartij.tick.core.design.RowDivider
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.settingsPage
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.rememberPhoneAsk
import nl.detussenpartij.tick.rememberPlacesInUse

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

/** The screen without its wiring: drawn from [checks] alone, so a test or a screenshot can show every state. */
@Composable
internal fun PhoneScreenContent(checks: List<PhoneCheckRow>, onAllow: (PhoneCheck) -> Unit) {
    val sp = TickTheme.spacing
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.card
    Column(
        modifier = Modifier.fillMaxSize().background(TickTheme.settingsPage).verticalScroll(rememberScrollState()).padding(horizontal = sp.page).padding(top = sp.tight, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(sp.page),
    ) {
        BlockText(stringResource(if (checks.all { it.ok }) R.string.nat_phone_perms_ok else R.string.nat_phone_perms_note), quiet = true)
        if (checks.isNotEmpty()) Column(
            modifier = Modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.dp, colors.line, shape).padding(horizontal = 14.dp, vertical = sp.block),
            verticalArrangement = Arrangement.spacedBy(sp.block),
        ) {
            checks.forEachIndexed { at, row ->
                if (at > 0) RowDivider()
                CheckRow(row) { onAllow(row.check) }
            }
        }
    }
}

/** One thing the phone must allow: its name and what for, how it stands, and the button when it is not there yet. */
@Composable
private fun CheckRow(row: PhoneCheckRow, onAllow: () -> Unit) {
    val colors = TickTheme.colors
    val (name, why) = checkTexts(row.check)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.hair)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(name), style = TickTheme.type.body, color = colors.text, modifier = Modifier.weight(1f))
            Text(
                text = stringResource(if (row.ok) R.string.nat_phone_perm_ok else R.string.nat_phone_perm_missing),
                style = TickTheme.type.label,
                fontWeight = FontWeight.SemiBold,
                color = if (row.ok) colors.muted else colors.danger,
            )
        }
        Text(stringResource(why), style = TickTheme.type.meta, color = colors.muted)
        if (!row.ok) {
            Spacer(Modifier.height(TickTheme.spacing.tight))
            BlockButton(stringResource(R.string.nat_phone_perm_allow), onAllow)
        }
    }
}

/** What the phone does not allow, as the row and the warning in Settings name it; read again when the app comes back. */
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
    val missing = missing(enabled, facts)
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
    PhoneNoticeContent(missing(enabled, ask.facts).needed, onAllow = ask.go, onLeave = { BatteryChoice.leave(context) }) { nav.open(LegacyPhone.SCREEN) }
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
