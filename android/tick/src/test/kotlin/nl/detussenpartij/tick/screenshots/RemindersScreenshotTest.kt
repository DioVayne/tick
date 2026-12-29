package nl.detussenpartij.tick.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.settingsPage
import nl.detussenpartij.tick.core.notify.PushState
import nl.detussenpartij.tick.feature.reminders.RemindersSettingsContent
import nl.detussenpartij.tick.feature.reminders.RemindersStatus
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The test notification in Settings in its states, light and dark, in English and Dutch (see ShellScreenshotTest).
 * Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class RemindersScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    @Test fun `all is well`() = shots("reminders-on", RemindersStatus(on = true, sent = true))

    @Test fun `notifications are off`() = shots("reminders-off", RemindersStatus(on = false, push = PushState.NOT_CONFIGURED))

    @Test fun `nothing comes from the server`() = shots("reminders-push", RemindersStatus(on = true, push = PushState.NOT_IN_BUILD))

    private fun shots(name: String, status: RemindersStatus) {
        dir.mkdirs()
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) {
            RuntimeEnvironment.setQualifiers("+$lang-w411dp-h891dp-${if (night) "night" else "notnight"}-420dpi")
            // With -PlargeText: the largest text, into its own folder (LargeText). Without it this is the normal size.
            RuntimeEnvironment.setFontScale(LargeText.fontScale())
            captureRoboImage(File(LargeText.dir(dir), "$name-$lang-${if (night) "dark" else "light"}.png")) {
                TickTheme(textSize = LargeText.size) { Block(status) }
            }
        }
    }

    @Composable
    private fun Block(status: RemindersStatus) {
        Column(Modifier.fillMaxSize().background(TickTheme.settingsPage).padding(TickTheme.spacing.page), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
            RowHeading(stringResource(R.string.nat_head_check))
            RowGroup { RemindersSettingsContent(status, onTest = {}) }
        }
    }
}
