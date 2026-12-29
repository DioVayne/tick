package nl.detussenpartij.tick.feature.drive

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.feature.WatchesShell
import nl.detussenpartij.tick.core.settings.AccountSettings

/**
 * Driving mode (public/drive.js and driveview.js): while Tick is on the screen and the phone notices you drive
 * (faster than about 25 km/h for half a minute), a big, simple screen comes up with the tasks nearby and those of
 * today, each with a big button to tick it off. The drive is over after three minutes without moving; "Not now"
 * puts the screen away for this drive.
 *
 * The location is only used on the phone, only while Tick is shown, and only when Tick may already use it: this
 * feature never asks for a permission. Nothing is spoken, as in the web app.
 *
 * Two switches, and which is which:
 * - **the account's** (`driveMode` in `/config.js`, "Driving mode" in Settings, under "On the road" and
 *   "On all your devices", [DriveSettings]): off there is off on every device, as in the web app. "Never" on the screen turns
 *   this one off, as the web app does;
 * - **this phone's** (Settings → Features): the feature off on this phone alone.
 *
 * On a Tick that does not take settings from the app (an older server) the account's switch can only be changed in
 * the browser; "Never" then switches the feature off on this phone.
 */
object DriveFeature : Feature, WatchesShell {
    override val id = "drive"
    override val name: (@Composable () -> String) = { stringResource(R.string.set_drive) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_drive) }

    /**
     * There while the account has driving mode on, and on a Tick that lets the app change that also while it is
     * off: its switch in Settings must stay to turn it on again. The watching follows the account ([on]).
     */
    override fun available(ctx: FeatureContext): Boolean = on(ctx.server) || ctx.server.flag(AccountSettings.SERVER_FLAG)

    /** Has the account driving mode on? */
    internal fun on(server: ServerConfig): Boolean = server.flag(FLAG)

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "drive",
            title = R.string.set_drive,
            group = SettingsGroup.Places,
            order = 30,
            words = R.string.nat_find_drive,
            heading = SettingsHeading.OnTheRoad,
            everyDevice = true,
            content = { DriveSettings() },
        ),
    )

    override fun destinations() = listOf(
        Destination(
            id = DEST,
            label = { stringResource(R.string.set_drive) },
            icon = DriveIcons.Car,
            content = { DriveScreen() },
            alone = true,
        ),
    )

    /** Watches the phone's location while the app is shown and opens the screen when a drive begins. */
    @Composable
    override fun Watch() = DriveWatch()

    /** Nobody drives a feature that is off; a next drive starts clean. */
    override fun stop() = DriveState.reset()

    const val DEST = "drive"
    private const val FLAG = "driveMode"
}
