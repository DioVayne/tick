package nl.detussenpartij.tick.screenshots

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.celebrate.CelebrateFeature
import nl.detussenpartij.tick.feature.celebrate.CoinPicture
import nl.detussenpartij.tick.feature.celebrate.CoinSvg
import nl.detussenpartij.tick.feature.celebrate.PartyArt
import nl.detussenpartij.tick.feature.celebrate.PartyNames
import nl.detussenpartij.tick.feature.celebrate.PartyPictures
import nl.detussenpartij.tick.feature.celebrate.PartySet
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.feature.welcome.WelcomeContent
import nl.detussenpartij.tick.feature.welcome.WelcomeView
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What milestone 6D added, in its states (Q-95): a copy for everyone when sharing, what is saved on the account but
 * stands in Display, the pictures of the party, the walk past the permissions, and the help when driving mode gets no
 * location. Each in English and Dutch, light and dark, and once with large text.
 * Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`; see ScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class PartDScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun file(name: String, lang: String, night: Boolean, fontScale: Float): File {
        dir.mkdirs()
        val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
        return File(dir, "$name-$lang-${if (night) "dark" else "light"}$font.png")
    }

    /** Every look: both languages light and dark, and Dutch (the longer words) with large text. */
    private fun looks(shot: (lang: String, night: Boolean, fontScale: Float) -> Unit) {
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) shot(lang, night, 1f)
        shot("nl", false, 1.5f)
    }

    // ---------- a copy for everyone ----------

    private fun tasks() = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    private fun share(name: String, screens: List<Screen>, setup: ShareServer.() -> Unit = {}, act: AppStage.(ShareTick) -> Unit = {}) = looks { lang, night, fontScale ->
        val tick = ShareTick(lang, setup)
        val stack = BackStack(screens)
        appStage(tick.tick, lang, night, fontScale, content = { Shell(tick.tick.features, stack) }) {
            act(tick)
            capture(file(name, lang, night, fontScale))
        }
    }

    @Test fun `in a task - one task together or a copy each`() = share("copy-choice", listOf(tasks(), Screen.Destination(Dest.TASK, "passport"))) {
        click(s(R.string.add_share))
        click(s(R.string.share_mode_copy))
    }

    @Test fun `someone who joined gets a copy only after a yes`() = share("copy-confirm", listOf(tasks(), Screen.Destination(Dest.TASK, "birthday"))) {
        click(s(R.string.add_share_set) + " Alex, Sanne")
        click(s(R.string.share_mode_copy))
        click("Alex")
    }

    private val sent: ShareServer.() -> Unit = {
        invites.clear()
        listInvites.clear()
        copies["bill"] = mutableListOf(ShareServer.Copy(alex, taken = true, progress = 0.5), ShareServer.Copy(sanne, taken = false))
        copies["call"] = mutableListOf(ShareServer.Copy(alex, taken = true, done = true), ShareServer.Copy(sanne, taken = true, progress = 0.1))
        copies["plants"] = mutableListOf(ShareServer.Copy(sanne, taken = false))
    }

    @Test fun `rows with the mark of their copies - waiting, how far, done`() = share("copy-rows", listOf(tasks()), setup = sent)

    @Test fun `the line Copies in a task - how far the others are`() = share("copy-detail", listOf(tasks(), Screen.Destination(Dest.TASK, "call")), setup = sent)

    @Test fun `a copy somebody sent you`() = share("copy-from", listOf(tasks(), Screen.Destination(Dest.TASK, "bill")), setup = {
        copyFrom["bill"] = alex
        copies["bill"] = mutableListOf(ShareServer.Copy(sanne, taken = true, progress = 0.75))
    })

    @Test fun `the composer - a new task as a copy for someone`() = share("copy-composer", listOf(tasks(), Screen.Destination(Dest.ADD, TaskView.All.arg))) {
        type(s(R.string.ui_new_task), if (s(R.string.share_you) == "Jij") "Weekend weg plannen" else "Plan the weekend away")
        click(s(R.string.add_share))
        click(s(R.string.share_mode_copy))
        click("Alex")
        click(s(R.string.nat_copy_for) + " Alex")
    }

    // ---------- on the account ----------

    /** The three settings under each other, each under its own title. */
    @Composable private fun AccountBlocks() {
        val sp = TickTheme.spacing
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(sp.page), verticalArrangement = Arrangement.spacedBy(sp.block)) {
            Text(stringResource(R.string.nat_display_account), style = TickTheme.type.heading, color = TickTheme.colors.text, modifier = Modifier.semantics { heading() })
            for (block in listOf(CelebrateFeature, DriveFeature, ManagerFeature).flatMap { it.settings(ServerConfig.NONE) }) {
                Column(verticalArrangement = Arrangement.spacedBy(sp.gap)) {
                    Text(stringResource(block.title), style = TickTheme.type.label, fontWeight = FontWeight.SemiBold, color = TickTheme.colors.text, modifier = Modifier.semantics { heading() })
                    block.content()
                }
            }
        }
    }

    private fun account(name: String, app: Boolean = true, offline: Boolean = false, setup: SettingsServer.() -> Unit = {}) = looks { lang, night, fontScale ->
        val sample = SettingsTick(lang, app, setup)
        sample.tick.server.offline = offline
        appStage(sample.tick, lang, night, fontScale, content = { AccountBlocks() }) { capture(file(name, lang, night, fontScale)) }
    }

    @Test fun `the celebration, driving mode and Tidy up of the account`() = account("display-account") { celebration = "animals" }

    @Test fun `the same without a connection - shown, not to change`() = account("display-account-offline", offline = true) { tickmanager = false }

    @Test fun `the same with an older login - log in again to change them`() = account("display-account-relogin", app = false)

    @Test fun `the same on a Tick that keeps its settings for the browser`() = account("display-account-web") { appSettings = false }

    // ---------- the pictures of the party ----------

    private val feest = File("../../public/feest")

    @Test fun `coins of the Critters, as they pop in and as they stand`() = looks { lang, night, fontScale ->
        val coins = listOf("abbi", "bobo", "mimi", "zuzu").filter { it in PartyNames.ANIMALS }.ifEmpty { PartyNames.ANIMALS.take(4) }
            .map { CoinPicture(CoinSvg.read(File(feest, "diertjes/$it.svg").readText())!!) }
        val sample = SampleTick(lang)
        appStage(sample, lang, night, fontScale, content = {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Standing still (animations off), a third of a second in, and at rest with the sparkles mid-twinkle.
                for (ms in listOf<Float?>(null, 300f, 900f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (coin in coins.take(3)) Canvas(Modifier.size(PartySet.ANIMALS.widthDp.dp, PartySet.ANIMALS.heightDp.dp)) { coin.draw(this, ms) }
                    }
                }
                // Big, to see the drawing itself.
                Canvas(Modifier.size(300.dp)) { coins.last().draw(this, 900f) }
            }
        }) { capture(file("party-coins", lang, night, fontScale)) }
    }

    @Test fun `pixel animations of the Pixel party, with hard pixels at twice their size`() = looks { lang, night, fontScale ->
        val pictures = PartyPictures(File(RuntimeEnvironment.getApplication().cacheDir, "shots-${System.nanoTime()}"), Dispatchers.Unconfined)
        val fetch: suspend (String, File, Int) -> Boolean = { path, into, _ ->
            into.parentFile?.mkdirs()
            File(feest, path.removePrefix("/feest/")).copyTo(into, overwrite = true)
            true
        }
        val films = PartyNames.PIXEL.take(4).map { runBlocking { pictures.load(PartySet.PIXEL, it, fetch) } as PartyArt.Film }
        val sample = SampleTick(lang)
        appStage(sample, lang, night, fontScale, content = {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (pair in films.chunked(2)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (film in pair) {
                            Canvas(Modifier.size(PartySet.PIXEL.widthDp.dp, PartySet.PIXEL.heightDp.dp)) {
                                drawImage(film.frame(), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.None)
                            }
                        }
                    }
                }
            }
        }) { capture(file("party-pixel", lang, night, fontScale)) }
    }

    // ---------- the walk after logging in ----------

    private fun walk(name: String, view: WelcomeView) = looks { lang, night, fontScale ->
        val sample = SampleTick(lang)
        appStage(sample, lang, night, fontScale, content = { WelcomeContent(view, onAllow = {}, onSkip = {}, onLeave = {}) }) { capture(file(name, lang, night, fontScale)) }
    }

    @Test fun `the walk - notifications, the first of four`() = walk("welcome-notifications", WelcomeView(PhoneCheck.NOTIFICATIONS, 1, 4))

    @Test fun `the walk - location all the time`() = walk("welcome-always", WelcomeView(PhoneCheck.LOCATION_ALWAYS, 3, 4))

    @Test fun `the walk - not slowed down in the background`() = walk("welcome-battery", WelcomeView(PhoneCheck.BATTERY, 4, 4))

    @Test fun `the walk - its last page`() = walk("welcome-end", WelcomeView(null, 5, 4))

    // ---------- driving mode without a location ----------

    @Test fun `driving mode gets no location - what to look at`() = looks { lang, night, fontScale ->
        val sample = SampleTick(lang)
        appStage(sample, lang, night, fontScale, content = {
            Box(Modifier.fillMaxSize().background(TickTheme.colors.bg)) {
                TickDialogInScreen(onDismiss = {}, title = stringResource(R.string.set_drive), text = stringResource(R.string.nat_drive_no_fix)) {
                    DialogButton(stringResource(R.string.drive_no_fix_ok), Modifier.fillMaxWidth(), onClick = {})
                }
            }
        }) { capture(file("drive-no-fix", lang, night, fontScale)) }
    }
}
