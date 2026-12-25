package nl.detussenpartij.tick.screenshots

import androidx.compose.material3.DrawerValue
import nl.detussenpartij.tick.core.design.RowDensity
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.ui.Screen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings as a whole and how the app looks (milestone 6): the list in groups, every block of Settings itself as a
 * screen of its own, What's new, Help, the wide window, and the colour theme Retro on the screens a person sees
 * most. Light and dark, in English and Dutch. Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`.
 *
 * The list of Settings itself is `settings-*` in [ScreenshotTest].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SettingsScreenshotTest {
    private val shots = ScreenshotTest()

    private val today = Screen.Destination(Dest.TODAY)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private fun settings(block: String? = null) = Screen.Destination(Dest.SETTINGS, block)
    private val help = Screen.Destination("help")

    private fun retro(lang: String) = SampleTick(lang).also { tick -> tick.look.change { it.copy(palette = "retro") } }
    private fun unseen(lang: String) = SampleTick(lang).also { it.newsSeen = null }

    // ---------- the blocks of Settings itself ----------

    @Test fun `Display`() = shots.everyLook { lang, night -> shots.shell("settings-display", lang, night, today, settings(), settings("display")) }

    @Test fun `Display with the largest text and the most room`() {
        shots.shell("settings-display-xl-roomy", "nl", false, today, settings("display"), sample = { lang ->
            SampleTick(lang).also { tick -> tick.look.change { it.copy(textSize = TextSize.XL, density = RowDensity.Roomy) } }
        })
        shots.shell("settings-display-s-compact", "en", true, today, settings("display"), sample = { lang ->
            SampleTick(lang).also { tick -> tick.look.change { it.copy(textSize = TextSize.S, density = RowDensity.Compact) } }
        })
    }

    @Test fun `Features`() = shots.everyLook { lang, night -> shots.shell("settings-features", lang, night, today, settings(), settings("features")) }

    @Test fun `the account and About`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            shots.shell("settings-account", lang, night, today, settings(), settings("account"))
            shots.shell("settings-about", lang, night, today, settings(), settings("about"))
        }
    }

    /** The block of a feature, in the card it was made for: notifications. */
    @Test fun `the block of a feature`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) shots.shell("settings-block-reminders", lang, night, today, settings(), settings("reminders"))
    }

    // ---------- What's new ----------

    @Test fun `What's new`() = shots.everyLook { lang, night -> shots.shell("news", lang, night, today, settings(), settings("news"), sample = ::unseen) }

    @Test fun `the dot that says there is news, at More, in the menu and in Settings`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            shots.shell("news-dot-settings", lang, night, today, settings(), sample = ::unseen)
            shots.shell("news-dot-menu", lang, night, today, drawer = DrawerValue.Open, sample = ::unseen)
        }
    }

    // ---------- Help ----------

    @Test fun `Help`() = shots.everyLook { lang, night -> shots.shell("help", lang, night, today, help) }

    @Test fun `the menu with Help`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) shots.shell("menu-help", lang, night, today, drawer = DrawerValue.Open)
    }

    // ---------- a wide window ----------

    @Test fun `Settings in a wide window`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            shots.shell("settings-wide", lang, night, today, settings(), width = 900)
            shots.shell("settings-wide-features", lang, night, today, settings("features"), width = 900)
            shots.shell("help-wide", lang, night, today, help, width = 900)
        }
    }

    // ---------- the colour theme Retro ----------

    @Test fun `Retro, the tasks`() {
        for (night in listOf(false, true)) {
            shots.shell("retro-tasks", "en", night, tasks, sample = ::retro)
            shots.shell("retro-today", "nl", night, today, sample = ::retro)
        }
    }

    @Test fun `Retro, an open task`() {
        for (night in listOf(false, true)) shots.shell("retro-task", "en", night, tasks, Screen.Destination(Dest.TASK, "bill"), sample = ::retro)
    }

    @Test fun `Retro, Settings and Display`() {
        for (night in listOf(false, true)) {
            shots.shell("retro-settings", "nl", night, today, settings(), sample = ::retro)
            shots.shell("retro-display", "en", night, today, settings("display"), sample = ::retro)
            shots.shell("retro-features", "en", night, today, settings("features"), sample = ::retro)
        }
    }

    @Test fun `Retro, the sheet for a new task and the menu`() {
        for (night in listOf(false, true)) {
            shots.shell("retro-add", "en", night, today, Screen.Destination(Dest.ADD, TaskView.Today.arg), sample = ::retro)
            shots.shell("retro-menu", "nl", night, today, drawer = DrawerValue.Open, sample = ::retro)
        }
    }

    // ---------- large text ----------

    @Test fun `large text, one and a half times`() {
        shots.shell("settings-display", "nl", false, today, settings("display"), fontScale = 1.5f)
        shots.shell("settings-features", "en", true, today, settings("features"), fontScale = 1.5f)
        shots.shell("help", "nl", false, today, help, fontScale = 1.5f)
        shots.shell("news", "en", false, today, settings("news"), fontScale = 1.5f, sample = ::unseen)
    }
}
