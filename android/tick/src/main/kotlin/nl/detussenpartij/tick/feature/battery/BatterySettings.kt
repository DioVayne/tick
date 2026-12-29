package nl.detussenpartij.tick.feature.battery

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyLocation.BatteryState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.FactRow
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.RowIcon
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.WarningCard

/**
 * The page "Battery" in Settings: whether Android may slow Tick down in the background, the button that asks Android to
 * stop doing that (shown while it does; the Google Play build opens the app's settings instead), and the steps for
 * this brand with the way to the app's page in the phone's settings.
 */
@Composable
internal fun BatterySettings() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var state by remember { mutableStateOf(LegacyLocation.batteryState(context)) }

    // Back from the phone's settings: look again.
    LifecycleResumeEffect(Unit) {
        state = LegacyLocation.batteryState(context)
        onPauseOrDispose {}
    }

    BatterySettingsContent(
        state = state,
        onAsk = { activity?.let(LegacyLocation::askBattery) },
        onOpenSettings = { activity?.let(LegacyLocation::openBatterySettings) },
    )
}

/** The second line of its row: does Android slow Tick down? */
@Composable
internal fun batterySubtitle(): String {
    val context = LocalContext.current
    var free by remember { mutableStateOf(LegacyLocation.batteryState(context).unrestricted) }
    LifecycleResumeEffect(Unit) {
        free = LegacyLocation.batteryState(context).unrestricted
        onPauseOrDispose {}
    }
    return stringResource(if (free) R.string.nat_battery_free else R.string.nat_battery_slow)
}

/** The page without its wiring: drawn from [state] alone. */
@Composable
internal fun BatterySettingsContent(state: BatteryState, onAsk: () -> Unit, onOpenSettings: () -> Unit) {
    if (state.unrestricted) RowGroup { FactRow(stringResource(R.string.nat_battery_free), icon = RowIcon.Plain(TickIcons.Check), live = true) }
    else WarningCard(TickIcons.Battery, stringResource(R.string.nat_battery_slow), stringResource(R.string.nat_battery_late), RowButton(stringResource(R.string.nat_battery_button), onClick = onAsk))
    Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        RowHeading(stringResource(R.string.nat_battery_brand_toggle, state.brand))
        RowGroup {
            RowBox { Text(stringResource(state.steps), style = TickTheme.type.body, color = TickTheme.colors.text) }
            OpenRow(stringResource(R.string.nat_battery_open_settings), icon = RowIcon.Plain(TickIcons.Outside), action = true, onClick = onOpenSettings)
        }
    }
}
