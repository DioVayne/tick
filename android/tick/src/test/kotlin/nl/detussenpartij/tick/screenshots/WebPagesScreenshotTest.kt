package nl.detussenpartij.tick.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.design.CardRow
import nl.detussenpartij.tick.core.design.RowCard
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.web.WebPageFrame
import nl.detussenpartij.tick.core.web.WebPhase
import nl.detussenpartij.tick.feature.webpages.WebPageTexts
import nl.detussenpartij.tick.feature.webpages.WebPagesFeature
import nl.detussenpartij.tick.feature.webpages.WebPagesRows
import nl.detussenpartij.tick.feature.webpages.pageNames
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

    /** Everyone: the account, the data, Home Assistant and Advanced. */
    @Test fun `the block in Settings`() = shots("web-settings") { Block(ServerConfig(flags = mapOf("webLogin" to true))) }

    /** An administrator on a Tick with calendars and AI features: every row, and the way to the browser. */
    @Test fun `the block in Settings with every row`() {
        val all = ServerConfig(flags = mapOf("webLogin" to true, "calendarFeeds" to true, "aiManager" to true, "isAdmin" to true))
        shots("web-settings-all") { Block(all) }
        shots("web-settings-all", langs = listOf("nl"), nights = listOf(false), fontScale = 1.5f) { Block(all) }
    }

    /** The block as the app shows it, a screen of its own in Settings: an administrator on a Tick with calendars and AI features. */
    @Test fun `the block inside the app's Settings`() {
        val app = ScreenshotTest()
        val everything = { lang: String ->
            SampleTick(lang, kind = Account.KIND_APP).also { tick ->
                tick.features.setServerConfig(ServerConfig(flags = mapOf("webLogin" to true, "calendarFeeds" to true, "aiManager" to true, "isAdmin" to true)))
            }
        }
        val settings = Screen.Destination(Dest.SETTINGS)
        app.everyLook { lang, night ->
            app.shell("settings-webpages", lang, night, Screen.Destination(Dest.TODAY), settings, Screen.Destination(Dest.SETTINGS, WebPagesFeature.id), sample = everything)
        }
        app.shell("settings-webpages", "nl", false, Screen.Destination(Dest.TODAY), settings, Screen.Destination(Dest.SETTINGS, WebPagesFeature.id), fontScale = 1.5f, sample = everything)
    }

    @Test fun `the map of the place chooser, opening`() = shots("web-map-loading") {
        WebPageFrame(title = stringResource(R.string.nat_place_map), texts = WebPageTexts, phase = WebPhase.LOADING, onBack = {}, onClose = {}, onRetry = {}, onLogin = {}, waitBeforeLoadingText = false) {}
    }

    /** The row in the list of Settings, as that screen draws it: the second line names the pages this person has. */
    @Test fun `the row in the list of Settings names the pages`() {
        val few = ServerConfig(flags = mapOf("webLogin" to true))
        val all = ServerConfig(flags = mapOf("webLogin" to true, "calendarFeeds" to true, "aiManager" to true, "isAdmin" to true))
        shots("web-settings-row", nights = listOf(false)) { Rows(few, all) }
        shots("web-settings-row", langs = listOf("nl"), nights = listOf(true)) { Rows(few, all) }
        shots("web-settings-row", langs = listOf("nl"), nights = listOf(false), fontScale = 1.5f) { Rows(few, all) }
    }

    @Composable
    private fun Rows(vararg servers: ServerConfig) {
        Column(Modifier.fillMaxSize().background(TickTheme.colors.bg).padding(TickTheme.spacing.page), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
            for (server in servers) {
                RowCard {
                    CardRow(title = stringResource(R.string.nat_web_section), icon = TickIcons.Data, subtitle = pageNames(WebPagesFeature.rows(server)), onClick = {})
                }
            }
        }
    }

    @Composable
    private fun Block(server: ServerConfig) {
        Column(Modifier.fillMaxSize().background(TickTheme.colors.bg).verticalScroll(rememberScrollState()).padding(TickTheme.spacing.page)) {
            Text(stringResource(R.string.nat_web_section), style = TickTheme.type.heading, color = TickTheme.colors.text, modifier = Modifier.padding(bottom = TickTheme.spacing.pad))
            WebPagesRows(entries = WebPagesFeature.rows(server), admin = WebPagesFeature.adminRow(server), onOpen = {}, onAdmin = {})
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
