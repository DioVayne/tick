package nl.detussenpartij.tick.feature.battery

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockFold
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyLocation.BatteryState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme

/**
 * The battery block in Settings: whether Android may slow Tick down in the background, the button that asks Android to
 * stop doing that (shown while it does; the Google Play build opens the app's settings instead), and the steps for
 * this brand, open as long as Android still holds Tick back unless you folded them yourself.
 */
@Composable
internal fun BatterySettings() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var state by remember { mutableStateOf(LegacyLocation.batteryState(context)) }
    // null: not touched, so it follows the state.
    var open by rememberSaveable { mutableStateOf<Boolean?>(null) }

    // Back from the phone's settings: look again.
    LifecycleResumeEffect(Unit) {
        state = LegacyLocation.batteryState(context)
        onPauseOrDispose {}
    }

    BatterySettingsContent(
        state = state,
        open = open ?: !state.unrestricted,
        onAsk = { activity?.let(LegacyLocation::askBattery) },
        onToggle = { open = !(open ?: !state.unrestricted) },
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

/** The block without its wiring: drawn from [state] alone. */
@Composable
internal fun BatterySettingsContent(state: BatteryState, open: Boolean, onAsk: () -> Unit, onToggle: () -> Unit, onOpenSettings: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        BlockText(stringResource(if (state.unrestricted) R.string.nat_battery_status_free else R.string.nat_battery_status_limited), live = true)
        if (!state.unrestricted) BlockButton(stringResource(R.string.nat_battery_button), onAsk)
        BlockFold(stringResource(R.string.nat_battery_brand_toggle, state.brand), open = open, onToggle = onToggle) {
            BlockText(stringResource(state.steps))
            BlockButton(stringResource(R.string.nat_battery_open_settings), onOpenSettings)
        }
    }
}
