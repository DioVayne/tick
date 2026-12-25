package nl.detussenpartij.tick.feature.battery

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * Help with battery saving: some phones (Samsung and Xiaomi above all) stop an app in the background, and then a
 * place alert or a reminder comes late or not at all. This feature is one block in Settings: whether Android holds
 * Tick back, a button to change that, and the steps for the brand of this phone. The logic is the code of the old app
 * (`src/main/java`: Battery, BatteryPlan).
 *
 * The Google Play build may not ask Android for the exemption directly (Play's rules; it does not have the
 * permission): there the button opens the app's page in the phone's settings and the block only explains.
 *
 * It starts nothing and has no switch: it is information, and it is there for every build.
 */
object BatteryFeature : Feature {
    override val id = "battery"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_battery_dialog_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_battery) }

    override val userSwitchable: Boolean get() = false

    override val settingsSection = SettingsSection(
        id = "battery",
        title = { stringResource(R.string.nat_battery_dialog_title) },
        order = 24,
        group = SettingsGroup.Use,
        icon = TickIcons.Battery,
        subtitle = { stringResource(R.string.nat_line_battery) },
        content = { BatterySettings() },
    )
}
