package nl.detussenpartij.tick.screenshots

import nl.detussenpartij.tick.PhoneFacts
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.ui.Screen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A permission that is missing: the orange dot on the gear, and the line on Today. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class RightsScreenshotTest {
    private val shots = ScreenshotTest()
    private val today = Screen.Destination(Dest.TODAY)
    private val none = ALLOWED.copy(notifications = false, notificationPermission = false)
    private val late = ALLOWED.copy(exactAlarms = false)

    private fun sample(facts: PhoneFacts, retro: Boolean = false) = { lang: String ->
        SampleTick(lang).also { tick ->
            tick.phone = facts
            if (retro) tick.look.change { it.copy(palette = TickPalettes.Retro.id) }
        }
    }

    @Test fun `the dot on the gear and the line on Today`() {
        shots.everyLook { lang, night ->
            shots.shell("rights-none", lang, night, today, sample = sample(none))
            shots.shell("rights-late", lang, night, today, sample = sample(late))
            shots.shell("rights-late-retro", lang, night, today, sample = sample(late, retro = true))
            shots.shell("rights-late-tablet", lang, night, today, width = 1280, height = 800, sample = sample(late))
        }
        for (lang in listOf("en", "nl")) {
            shots.shell("rights-late-360", lang, false, today, width = 360, sample = sample(late))
            shots.shell("rights-none-360", lang, false, today, width = 360, fontScale = 1.5f, sample = sample(none))
            shots.shell("rights-late-360", lang, false, today, width = 360, fontScale = 1.5f, sample = sample(late))
        }
        shots.shell("rights-list", "nl", false, today, Screen.Destination(Dest.TASKS, TaskView.All.arg), sample = sample(late))
    }
}
