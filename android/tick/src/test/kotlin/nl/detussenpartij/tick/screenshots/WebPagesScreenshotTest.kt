package nl.detussenpartij.tick.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.web.WebPageFrame
import nl.detussenpartij.tick.core.web.WebPhase
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
import nl.detussenpartij.tick.feature.webpages.WebPageTexts
import nl.detussenpartij.tick.ui.Screen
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

    /** The rows in Settings, for an administrator on a Tick with calendars and AI features: every page there is. */
    @Test fun `the rows of the pages in Settings`() {
        val app = ScreenshotTest()
        val everything = { lang: String ->
            SampleTick(lang, kind = Account.KIND_APP).also { tick ->
                tick.features.setServerConfig(ServerConfig(flags = mapOf("webLogin" to true, "calendarFeeds" to true, "aiManager" to true, "isAdmin" to true)))
            }
        }
        for (group in listOf(SettingsGroup.Account, SettingsGroup.Time)) app.everyLook { lang, night ->
            app.shell("settings-webpages-${group.name.lowercase()}", lang, night, Screen.Destination(Dest.TODAY), Screen.Destination(Dest.SETTINGS), Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(group)), sample = everything)
        }
    }

    @Test fun `the map of the place chooser, opening`() = shots("web-map-loading") {
        WebPageFrame(title = stringResource(R.string.nat_place_map), texts = WebPageTexts, phase = WebPhase.LOADING, onBack = {}, onClose = {}, onRetry = {}, onLogin = {}, waitBeforeLoadingText = false) {}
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

    private fun shots(name: String, langs: List<String> = listOf("en", "nl"), nights: List<Boolean> = listOf(false, true), fontScale: Float = 1f, content: @Composable () -> Unit) {
        dir.mkdirs()
        val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
        try {
            for (lang in langs) for (night in nights) {
                RuntimeEnvironment.setQualifiers("+$lang-w411dp-h891dp-${if (night) "night" else "notnight"}-420dpi")
                // With -PlargeText: the largest text, into its own folder (LargeText). Without it the size that was asked.
                RuntimeEnvironment.setFontScale(LargeText.fontScale(fontScale))
                captureRoboImage(File(LargeText.dir(dir), "$name-$lang-${if (night) "dark" else "light"}$font.png")) {
                    TickTheme(textSize = LargeText.size) { content() }
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }
}
