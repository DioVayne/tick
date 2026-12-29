package nl.detussenpartij.tick.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.captureRoboImage
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.feature.quickadd.QuickAddFeature
import nl.detussenpartij.tick.feature.quickadd.QuickAddSettingsContent
import nl.detussenpartij.tick.feature.widget.WidgetFeature
import nl.detussenpartij.tick.feature.widget.WidgetSettingsContent
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The Settings blocks of the widget and Quick add, drawn to PNG files: each under its own title, as the Settings
 * screen shows them. For people to look at; see [ScreenshotTest] for how to run it. (The widget itself and the Quick
 * add window are the old app's own views, not Compose: look at those on a phone.)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class WidgetScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    @Test fun `the widget without and with widgets on the home screen, and Quick add`() = shots("widget-quickadd") {
        Block(settingTitle(WidgetFeature, "widget.settings")) { WidgetSettingsContent(count = 0, onOpen = {}) }
        Block(settingTitle(WidgetFeature, "widget.settings")) { WidgetSettingsContent(count = 2, onOpen = {}) }
        Block(settingTitle(QuickAddFeature)) { QuickAddSettingsContent(keepOpen = true, onKeepOpen = {}, onOpen = {}) }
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
