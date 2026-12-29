package nl.detussenpartij.tick.feature.road

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * "On time on the road": Android tells when you start driving or cycling, and the arrival circles of place alerts
 * grow for that ride, so the notification comes before you have passed the place. The work is the code of the old app
 * (`src/main/java`: Road, RoadPlan, ActivityReceiver); this feature adds its block to Settings, with the switch.
 *
 * Not in the Google Play build: it needs the permission "Physical activity", which that build does not have (the
 * app's feature list leaves the id out, and [available] says the same).
 *
 * The user turns it on in its own block, after an explanation (it is off until then), so it has no second switch under
 * Features. The subscription itself belongs to place alerts: `LegacyLocation.startPlaces` subscribes when this switch
 * is on, and switching place alerts off ends it.
 */
object RoadFeature : Feature {
    override val id = "road"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_road_dialog_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_road) }

    init {
        LegacyLocation.install()
    }

    override val userSwitchable: Boolean get() = false

    override fun available(ctx: FeatureContext): Boolean = !ctx.build.playStore && LegacyLocation.roadAvailable()

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "road",
            title = R.string.nat_road_dialog_title,
            group = SettingsGroup.Places,
            order = 20,
            words = R.string.nat_find_road,
            heading = SettingsHeading.OnTheRoad,
            // Without location notifications there is nothing to be on time for.
            needs = "places",
            content = { RoadSettings() },
        ),
    )

    // The feature left the app (a build without it): the subscription ends; the user's own choice is kept.
    override fun stop() = LegacyLocation.stopRoad()
}
