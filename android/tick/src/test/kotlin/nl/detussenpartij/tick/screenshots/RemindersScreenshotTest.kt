package nl.detussenpartij.tick.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.notify.PushState
import nl.detussenpartij.tick.feature.reminders.RemindersSettingsContent
import nl.detussenpartij.tick.feature.reminders.RemindersStatus
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The Notifications block of Settings in its states, light and dark, in English and Dutch (see ShellScreenshotTest).
 * Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class RemindersScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    @Test fun `all is well`() = shots("reminders-on", RemindersStatus(allowed = true, exact = true, push = PushState.ON, said = R.string.set_push_test_sent))

    @Test fun `notifications are off`() = shots("reminders-off", RemindersStatus(allowed = false, exact = false, push = PushState.NOT_CONFIGURED))

    @Test fun `the phone blocks notifications`() = shots("reminders-blocked", RemindersStatus(allowed = false, exact = true, push = PushState.NOT_IN_BUILD, blocked = true))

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
        Column(Modifier.fillMaxSize().background(TickTheme.colors.bg).padding(TickTheme.spacing.page)) {
            Text(stringResource(R.string.set_notifications), style = TickTheme.type.heading, color = TickTheme.colors.text, modifier = Modifier.padding(bottom = TickTheme.spacing.pad))
            RemindersSettingsContent(status, onTest = {}, onOpenNotificationSettings = {}, onOpenExactSetting = {})
        }
    }
}
