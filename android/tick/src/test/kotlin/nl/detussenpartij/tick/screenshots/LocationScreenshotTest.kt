package nl.detussenpartij.tick.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import nl.detussenpartij.tick.LegacyLocation.Arrivals
import nl.detussenpartij.tick.LegacyLocation.BatteryState
import nl.detussenpartij.tick.LegacyLocation.PlaceCheckResult
import nl.detussenpartij.tick.LegacyLocation.PlaceCheckState
import nl.detussenpartij.tick.LegacyLocation.PlacesState
import nl.detussenpartij.tick.LegacyLocation.RoadState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.feature.battery.BatteryFeature
import nl.detussenpartij.tick.feature.battery.BatterySettingsContent
import nl.detussenpartij.tick.feature.placecheck.PlaceCheckFeature
import nl.detussenpartij.tick.feature.placecheck.PlaceCheckSettingsContent
import nl.detussenpartij.tick.feature.places.PlacesFeature
import nl.detussenpartij.tick.feature.places.PlacesLogContent
import nl.detussenpartij.tick.feature.places.PlacesSettingsContent
import nl.detussenpartij.tick.feature.road.RoadFeature
import nl.detussenpartij.tick.feature.road.RoadSettingsContent
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * What Settings has around place alerts, drawn to PNG files: each under its own title, as the Settings screen
 * shows them, in a state where everything is to be seen (something still needed, the log, the steps for this phone open). For people to look at; see [ShellScreenshotTest] for how to run it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LocationScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    @Test fun `place alerts, when something is still needed and the log`() = shots("places") {
        Block(settingTitle(PlacesFeature)) {
            PlacesSettingsContent(
                state = PlacesState(notifications = true, channelBlocked = false, fine = true, background = false, systemLocation = true, skipped = 2),
                onEnable = {},
            )
        }
        Block(settingTitle(PlacesFeature)) {
            PlacesSettingsContent(
                state = PlacesState(
                    notifications = true, channelBlocked = false, fine = true, background = true, systemLocation = true,
                    arrivals = Arrivals(12, 34.0), car = Arrivals(5, -80.0), bike = Arrivals(4, 10.0),
                ),
                onEnable = {},
            )
        }
        Block(stringResource(R.string.nat_geolog_title)) {
            PlacesLogContent(
                log = "24-12 17:42  Arrived at Shop: notification shown (Buy bread)\n24-12 17:40  3 places registered with Android\n24-12 08:05  Left Home: not shown, already done",
                onCopy = {},
            )
        }
    }

    @Test fun `the road, the battery and the test notification`() = shots("places-more") {
        Block(settingTitle(RoadFeature)) {
            RoadSettingsContent(RoadState(on = true, places = true, activity = true, carMargin = 750, bikeMargin = 150), onSwitch = {})
        }
        Block(settingTitle(BatteryFeature)) {
            BatterySettingsContent(
                state = BatteryState(unrestricted = false, canPrompt = true, brand = "Samsung", steps = R.string.nat_battery_steps_samsung),
                open = true, onAsk = {}, onToggle = {}, onOpenSettings = {},
            )
        }
        Block(settingTitle(PlaceCheckFeature)) {
            PlaceCheckSettingsContent(PlaceCheckState(PlaceCheckResult.ARRIVED, lateSeconds = 42, locked = false), onTest = {})
        }
    }

    /** A block as the Settings screen draws one: its title, then its content on a card. */
    @Composable private fun Block(title: String, content: @Composable () -> Unit) {
        Column(
            Modifier.fillMaxWidth().padding(TickTheme.spacing.page),
            verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad),
        ) {
            Text(title, style = TickTheme.type.heading, color = TickTheme.colors.text)
            Column(Modifier.fillMaxWidth().background(TickTheme.colors.fill, TickTheme.shapes.card).padding(TickTheme.spacing.block)) { content() }
        }
    }

    private fun shots(name: String, content: @Composable () -> Unit) {
        dir.mkdirs()
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) {
            RuntimeEnvironment.setQualifiers("+$lang-w411dp-h891dp-${if (night) "night" else "notnight"}-420dpi")
            // With -PlargeText: the largest text, into its own folder (LargeText). Without it this is the normal size.
            RuntimeEnvironment.setFontScale(LargeText.fontScale())
            captureRoboImage(File(LargeText.dir(dir), "$name-$lang-${if (night) "dark" else "light"}.png")) {
                TickTheme(textSize = LargeText.size) {
                    Column(Modifier.fillMaxWidth().background(TickTheme.colors.bg)) { content() }
                }
            }
        }
    }
}
