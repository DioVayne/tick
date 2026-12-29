package nl.detussenpartij.tick.feature.placecheck

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * Test feature `placecheck` (ARCHITECTURE.md, "Test features"): a test notification 15 seconds after a button, in the
 * channel of place alerts, so you can see with a locked screen whether a notification of Tick gets through on this
 * phone. The work is the code of the old app (`src/main/java`: PlaceCheck, PlaceCheckPlan); this feature is its block
 * in Settings.
 *
 * Only on a Tick whose owner lists `placecheck` in `TEST_FEATURES`: the server says so in `GET /api/config`, and the
 * registry of features turns this on and off with it. No switch for the user.
 */
object PlaceCheckFeature : Feature {
    override val id = "placecheck"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_placecheck_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_placecheck) }

    override val userSwitchable: Boolean get() = false

    override fun available(ctx: FeatureContext): Boolean = ctx.server.testFeature("placecheck")

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "placecheck",
            title = R.string.nat_placecheck_title,
            group = SettingsGroup.Phone,
            order = 40,
            words = R.string.nat_find_placecheck,
            heading = SettingsHeading.PlaceCheck,
            place = SettingsPlace.Page,
            icon = TickIcons.Bell,
            subtitle = { stringResource(R.string.nat_line_placecheck) },
            content = { PlaceCheckSettings() },
        ),
    )

    // The server no longer lists the test feature: a test that was still waiting does not come.
    override fun stop() = LegacyLocation.cancelPlaceCheck()
}
