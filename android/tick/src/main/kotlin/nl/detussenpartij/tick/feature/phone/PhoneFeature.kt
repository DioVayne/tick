package nl.detussenpartij.tick.feature.phone

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * This phone: the screen with what the phone must allow for the features that are on (each with a button to the
 * phone's question or settings screen), the warning on top of Settings while something of that is missing, and the
 * page about refreshing. The other things of the old app's screen "Tick on this phone" stand in Settings where they
 * belong: the account and logging out, the version, the battery, the log of place alerts.
 *
 * The screen is reached from Settings (Advanced, This phone), from the app shortcut "Phone settings"
 * (`phone_settings`) and from `tick://settings`. It also tells the server how the phone stands when that changed
 * (`DeviceStatus`, as the old screen did).
 *
 * No switch: it is the way to see what a feature still needs.
 */
object PhoneFeature : Feature {
    override val id = "phone"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_phone_perms_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_phone_perms_note) }

    override val userSwitchable: Boolean get() = false

    init {
        LegacyPhone.install()
    }

    override fun destinations() = listOf(
        Destination(
            id = LegacyPhone.SCREEN,
            label = { stringResource(R.string.nat_phone_perms_title) },
            icon = TickIcons.Info,
            content = { PhoneScreen() },
        ),
    )

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "phone",
            title = R.string.nat_phone_perms_title,
            group = SettingsGroup.Advanced,
            order = 10,
            words = R.string.nat_find_permissions,
            heading = SettingsHeading.Phone,
            place = SettingsPlace.Screen(LegacyPhone.SCREEN),
            icon = TickIcons.Phone,
            subtitle = { phoneSubtitle() },
            line = { stringResource(R.string.nat_now_permissions) },
            notice = { PhoneNotice() },
        ),
        SettingsSection(
            id = "sync",
            title = R.string.nat_phone_sync_title,
            group = SettingsGroup.Advanced,
            order = 50,
            words = R.string.nat_find_sync,
            heading = SettingsHeading.Phone,
            place = SettingsPlace.Page,
            icon = TickIcons.Repeat,
            subtitle = { syncSubtitle() },
            content = { SyncSettings() },
        ),
    )
}
