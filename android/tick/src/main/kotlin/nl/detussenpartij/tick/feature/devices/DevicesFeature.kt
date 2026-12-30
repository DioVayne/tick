package nl.detussenpartij.tick.feature.devices

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.settingsPage
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.settings.AccountSettings

/**
 * "Devices": the phones with the app and the browsers that get notifications of this account, as the block of the
 * web app's Settings shows them (`paintDevices` in public/settingsview.js). A screen of its own, reached from its
 * row in Settings; the list is asked from the server when the screen opens (`GET /api/devices`), so it is only
 * there with a connection. This phone is marked, and a tap on it leads to its permissions. A browser can be taken off the list;
 * another phone is logged out by revoking its key, on the page "Keys and webhook" of the web app, and linking one is done
 * from the web app too.
 *
 * Only on a Tick that lets the app's own key read the list (`appSettings` in `GET /api/config`). No switch.
 */
object DevicesFeature : Feature {
    override val id = "devices"
    override val name: (@Composable () -> String) = { stringResource(R.string.set_devices) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_devices) }
    override val userSwitchable = false

    /** The screen. */
    const val SCREEN = "devices"

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(AccountSettings.SERVER_FLAG)

    override fun destinations() = listOf(
        Destination(
            id = SCREEN,
            label = { stringResource(R.string.set_devices) },
            icon = TickIcons.Info,
            page = { TickTheme.settingsPage },
            content = { DevicesScreen() },
        ),
    )

    /** A row that opens the screen. */
    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "devices",
            title = R.string.set_devices,
            group = SettingsGroup.Account,
            order = 30,
            words = R.string.nat_find_devices,
            place = SettingsPlace.Screen(SCREEN),
            icon = TickIcons.Phone,
            subtitle = { stringResource(R.string.nat_line_devices) },
        ),
    )
}
