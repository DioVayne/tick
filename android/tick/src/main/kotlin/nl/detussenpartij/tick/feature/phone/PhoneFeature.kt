package nl.detussenpartij.tick.feature.phone

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * "Tick on this phone": the screen about the app on this phone, as the old app had (MainActivity, `tick://settings`).
 * What the old screen showed and no other feature shows in its own Settings block is here: which Tick and which
 * account this phone is on, what the phone must still allow for the features that are on (each with a button to the
 * phone's question or settings screen), how the sync stands, the version and the kind of build, and logging out.
 * The other blocks of the old screen live in Settings, with their feature (place alerts, the battery, the widget,
 * calendars on this phone, updates).
 *
 * Reached from its block on top of Settings and from the app shortcut "Phone settings" (`phone_settings`). It also
 * tells the server how the phone stands when that changed (`DeviceStatus`, as the old screen did).
 *
 * No switch: it is information, and the way to see what a feature still needs.
 */
object PhoneFeature : Feature {
    override val id = "phone"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_phone_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_phone_settings_note) }

    override val userSwitchable: Boolean get() = false

    init {
        LegacyPhone.install()
    }

    override fun destinations() = listOf(
        Destination(
            id = LegacyPhone.SCREEN,
            label = { stringResource(R.string.nat_phone_title) },
            icon = TickIcons.Info,
            content = { PhoneScreen() },
        ),
    )

    override val settingsSection = SettingsSection(
        id = "phone",
        title = { stringResource(R.string.nat_phone_title) },
        order = 40,
        group = SettingsGroup.You,
        icon = TickIcons.Phone,
        subtitle = { phoneSubtitle() },
        // The row opens the screen itself; the block below is what Settings draws where that screen is missing.
        opens = LegacyPhone.SCREEN,
        content = { PhoneSettings() },
    )
}
