package nl.detussenpartij.tick.feature.drive

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.WatchesShell

/**
 * Driving mode (public/drive.js and driveview.js): while Tick is on the screen and the phone notices you drive
 * (faster than about 25 km/h for half a minute), a big, simple screen comes up with the tasks nearby and those of
 * today, each with a big button to tick it off. The drive is over after three minutes without moving; "Not now"
 * puts the screen away for this drive.
 *
 * The location is only used on the phone, only while Tick is shown, and only when Tick may already use it: this
 * feature never asks for a permission. Nothing is spoken, as in the web app.
 *
 * It exists when the account has driving mode on (the setting "Driving mode" of Tick in the browser, `driveMode` in
 * `/config.js`), and the user can switch it off on this phone under Settings → Features. "Never" on the screen does
 * the latter: the account's own setting can only be changed in the browser (the server does not take it from the
 * app's key).
 */
object DriveFeature : Feature, WatchesShell {
    override val id = "drive"
    override val name: (@Composable () -> String) = { stringResource(R.string.set_drive) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_drive) }

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag("driveMode")

    override fun destinations() = listOf(
        Destination(
            id = DEST,
            label = { stringResource(R.string.set_drive) },
            icon = DriveIcons.Car,
            content = { DriveScreen() },
        ),
    )

    /** Watches the phone's location while the app is shown and opens the screen when a drive begins. */
    @Composable
    override fun Watch() = DriveWatch()

    /** Nobody drives a feature that is off; a next drive starts clean. */
    override fun stop() = DriveState.reset()

    const val DEST = "drive"
}
