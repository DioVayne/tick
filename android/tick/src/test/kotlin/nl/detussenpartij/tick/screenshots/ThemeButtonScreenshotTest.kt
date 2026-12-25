package nl.detussenpartij.tick.screenshots

import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.ui.Screen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The button light/dark at the right end of the top bar (the moon on a light screen, the sun on a dark one), on the
 * screen with the fullest bar: a list of your own, opened from Today, so with Back, the title, search, the dots of
 * the list and the button. Light and dark, in English and Dutch, in Retro, with large text and on a narrow phone.
 * Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`. What a tap does: ThemeButtonTest.
 *
 * The button is on every other screenshot of the shell too (`today-*`, `tasks-*`, `settings-*`, `help-*`, …).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ThemeButtonScreenshotTest {
    private val shots = ScreenshotTest()

    private val today = Screen.Destination(Dest.TODAY)
    private fun list(lang: String) = Screen.Destination(Dest.TASKS, TaskView.OneList(if (lang == "nl") "Boodschappen" else "Groceries").arg)

    private fun retro(lang: String) = SampleTick(lang).also { tick -> tick.look.change { it.copy(palette = "retro") } }
    private fun largest(lang: String) = SampleTick(lang).also { tick -> tick.look.change { it.copy(textSize = TextSize.XL) } }

    @Test fun `the button on a list, light and dark`() = shots.everyLook { lang, night -> shots.shell("theme-list", lang, night, today, list(lang)) }

    @Test fun `the button on Today, the start screen`() = shots.everyLook { lang, night -> shots.shell("theme-today", lang, night, today) }

    @Test fun `the button in Retro`() {
        for (night in listOf(false, true)) {
            shots.shell("theme-retro-list", "en", night, today, list("en"), sample = ::retro)
            shots.shell("theme-retro-today", "nl", night, today, sample = ::retro)
        }
    }

    /** The theme of the app counts, not the phone's: dark on a light phone has the sun, light on a dark phone the moon. */
    @Test fun `the button when the app has another theme than the phone`() {
        shots.shell("theme-chosen-dark", "en", false, today, list("en"), sample = { lang -> SampleTick(lang).also { it.look.setMode(ThemeMode.Dark) } })
        shots.shell("theme-chosen-light", "nl", true, today, list("nl"), sample = { lang -> SampleTick(lang).also { it.look.setMode(ThemeMode.Light) } })
    }

    @Test fun `large text, one and a half times`() {
        shots.shell("theme-list", "nl", false, today, list("nl"), fontScale = 1.5f)
        shots.shell("theme-list", "en", true, today, list("en"), fontScale = 1.5f)
    }

    /** 360 dp wide, text size XL on top of the phone's font at 150%: the title, search, the dots and the button. */
    @Test fun `a narrow phone with the largest text`() {
        for ((lang, night) in listOf("nl" to false, "en" to true)) {
            shots.shell("theme-narrow-xl-list", lang, night, today, list(lang), fontScale = 1.5f, width = 360, sample = ::largest)
            shots.shell("theme-narrow-xl-today", lang, night, today, fontScale = 1.5f, width = 360, sample = ::largest)
        }
        // And without a connection, with a change waiting: the quiet mark stands in the bar too.
        shots.shell("theme-narrow-xl-offline", "nl", false, today, list("nl"), fontScale = 1.5f, width = 360, sample = { lang -> largest(lang).also { it.server.offline = true } }) { it.tick("call") }
        shots.shell("theme-narrow-offline", "en", false, today, list("en"), width = 360, sample = { lang -> SampleTick(lang).also { it.server.offline = true } }) { it.tick("call") }
    }

    /** The gear next to it: blue while Settings is open, with the dot of "What's new", and with a refused change in the bar. */
    @Test fun `the gear, in Settings, with news and in the tightest bar`() {
        val settings = Screen.Destination(Dest.SETTINGS)
        for ((lang, night) in listOf("nl" to false, "en" to true)) {
            shots.shell("gear-settings", lang, night, today, settings)
            shots.shell("gear-news", lang, night, today, list(lang), sample = { SampleTick(it).also { t -> t.newsSeen = null } })
            shots.shell("gear-narrow-xl-refused", lang, night, today, list(lang), fontScale = 1.5f, width = 360, sample = { largest(it).also { t -> t.server.refuse = true; t.tick("parcel") } })
            shots.shell("gear-narrow-xl-settings", lang, night, today, settings, fontScale = 1.5f, width = 360, sample = ::largest)
        }
    }

    /** Delete in an open task: no question, the bar with Undo on the list, and for a subtask in the task it was in. */
    @Test fun `just deleted in an open task`() {
        val all = Screen.Destination(Dest.TASKS, TaskView.All.arg)
        for ((lang, night) in listOf("nl" to false, "en" to true)) {
            shots.shell("deleted-list", lang, night, all) { it.listActions.delete(it.task("shopping")) }
            shots.shell("deleted-subtask", lang, night, all, Screen.Destination(Dest.TASK, "shopping")) { it.listActions.delete(it.task("milk")) }
        }
    }
}
