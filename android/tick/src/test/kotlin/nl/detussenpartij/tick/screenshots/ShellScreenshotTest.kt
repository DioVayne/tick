package nl.detussenpartij.tick.screenshots

import com.github.takahirom.roborazzi.captureRoboImage
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws the app's screens to PNG files, so the look can be reviewed without a phone: every screen light and dark, in
 * English and Dutch. Not an assertion on pixels: the files are for people to look at.
 *
 * Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`; the files land in `<build folder>/tick/screenshots`.
 * A new screen gets a test here that calls [shots] with its content.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ShellScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    @Test fun `the shell with Today`() = shots("today") {
        val features = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches())
        Shell(features, BackStack(Screen.Destination(FeatureList.START)))
    }

    /** [content] inside the Tick theme, on a phone-sized screen, in every combination of language and light/dark. */
    private fun shots(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        dir.mkdirs()
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) {
            RuntimeEnvironment.setQualifiers("+$lang-w411dp-h891dp-${if (night) "night" else "notnight"}-420dpi")
            captureRoboImage(File(dir, "$name-$lang-${if (night) "dark" else "light"}.png")) {
                TickTheme { content() }
            }
        }
    }
}
