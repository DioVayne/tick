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
import nl.detussenpartij.tick.core.web.WebPageFrame
import nl.detussenpartij.tick.core.web.WebPhase
import nl.detussenpartij.tick.feature.webpages.WebPageTexts
import nl.detussenpartij.tick.feature.webpages.WebPagesSettings
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * "A web page in the app" while the page itself is not on screen: opening, without a connection, an older login, and
 * a failure; and the block in Settings that leads there. Light and dark, in English and Dutch. The page itself is the
 * web app's and is not drawn here. Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class WebPagesScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    @Test fun `opening`() = shots("web-loading") { Frame(WebPhase.LOADING) }

    @Test fun `without a connection`() = shots("web-offline") { Frame(WebPhase.OFFLINE) }

    @Test fun `a login from before web pages - log in again`() = shots("web-relogin") { Frame(WebPhase.NEEDS_LOGIN) }

    @Test fun `it did not work`() = shots("web-failed") { Frame(WebPhase.FAILED) }

    @Test fun `the block in Settings`() = shots("web-settings") {
        Column(Modifier.fillMaxSize().background(TickTheme.colors.bg).padding(TickTheme.spacing.page)) {
            Text(stringResource(R.string.nat_web_section), style = TickTheme.type.heading, color = TickTheme.colors.text, modifier = Modifier.padding(bottom = TickTheme.spacing.pad))
            WebPagesSettings()
        }
    }

    @Composable
    private fun Frame(phase: WebPhase) {
        WebPageFrame(
            title = stringResource(R.string.nat_web_account),
            texts = WebPageTexts,
            phase = phase,
            onBack = {},
            onClose = {},
            onRetry = {},
            onLogin = {},
            waitBeforeLoadingText = false,
        ) {}
    }

    private fun shots(name: String, content: @Composable () -> Unit) {
        dir.mkdirs()
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) {
            RuntimeEnvironment.setQualifiers("+$lang-w411dp-h891dp-${if (night) "night" else "notnight"}-420dpi")
            // With -PlargeText: the largest text, into its own folder (LargeText). Without it this is the normal size.
            RuntimeEnvironment.setFontScale(LargeText.fontScale())
            captureRoboImage(File(LargeText.dir(dir), "$name-$lang-${if (night) "dark" else "light"}.png")) {
                TickTheme(textSize = LargeText.size) { content() }
            }
        }
    }
}
