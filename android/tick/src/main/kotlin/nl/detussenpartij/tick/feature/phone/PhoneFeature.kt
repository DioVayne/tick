package nl.detussenpartij.tick.feature.phone

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.settingsPage
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * Permissions: what the phone must allow for the features that are on, each with the way to the phone's question or
 * settings screen; the group on top of Settings while something of that is missing ([RightsGroup]); and "Refresh now".
 * The other things of the old app's screen "Tick on this phone" stand in Settings where they belong.
 *
 * It is a page of Settings, and the same list is a screen of its own for the app shortcut "Permissions"
 * (`phone_settings`) and `tick://settings`. It also tells the server how the phone stands when that changed
 * (`DeviceStatus`, as the old screen did).
 *
 * No switch: it is the way to see what a feature still needs.
 */
object PhoneFeature : Feature {
    override val id = "phone"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_phone_perms_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_about_phone) }

    override val userSwitchable: Boolean get() = false

    init {
        LegacyPhone.install()
    }

    override fun destinations() = listOf(
        Destination(
            id = LegacyPhone.SCREEN,
            label = { stringResource(R.string.nat_phone_perms_title) },
            icon = TickIcons.Info,
            page = { TickTheme.settingsPage },
            content = { PhoneScreen() },
        ),
    )

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "phone",
            title = R.string.nat_phone_perms_title,
            group = SettingsGroup.Phone,
            order = 10,
            words = R.string.nat_find_permissions,
            place = SettingsPlace.Boxes,
            line = { SettingsLine.Says(phoneLine()) },
            notice = { RightsGroup() },
            content = { PhoneRights() },
        ),
        SettingsSection(
            id = "sync",
            title = R.string.nat_phone_refresh,
            group = SettingsGroup.Account,
            order = 50,
            words = R.string.nat_find_sync,
            content = { SyncSettings() },
        ),
    )
}
