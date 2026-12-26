package nl.detussenpartij.tick.screenshots

import androidx.compose.material3.DrawerValue
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.background.BackgroundFeature
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.help.HelpFeature
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
import nl.detussenpartij.tick.ui.Screen
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The screens with the background photo of the account behind them, to lay next to the web app with the same invented
 * picture (`bg-photo.png`, written here).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class BackgroundScreenshotTest {
    private val shots = ScreenshotTest()
    private val today = Screen.Destination(Dest.TODAY)
    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)

    @Before fun picture() {
        val dir = File(checkNotNull(System.getProperty("tick.screenshots.dir"))).apply { mkdirs() }
        File(dir, "bg-photo.png").writeBytes(BackgroundSample.PHOTO)
        BackgroundFeature.root(RuntimeEnvironment.getApplication().filesDir).deleteRecursively()
    }

    private fun sample(retro: Boolean): (String) -> SampleTick = { lang ->
        BackgroundSample.tick(lang).first.also { tick -> if (retro) tick.look.change { it.copy(palette = "retro") } }
    }

    private fun looks(name: String, vararg stack: Screen.Destination, drawer: DrawerValue = DrawerValue.Closed) {
        for (retro in listOf(false, true)) for (night in listOf(false, true)) {
            shots.shell("bg-$name${if (retro) "-retro" else ""}", "nl", night, *stack, drawer = drawer, sample = sample(retro))
        }
    }

    @Test fun `all tasks`() = looks("all", tasks())

    @Test fun `one list`() = looks("list", tasks(TaskView.OneList("Thuis")))

    @Test fun `Today`() = looks("today", today)

    @Test fun `the calendar`() = looks("calendar", Screen.Destination(CalendarFeature.DEST))

    @Test fun `the menu`() = looks("drawer", today, drawer = DrawerValue.Open)

    @Test fun `Settings and the group with the photo`() {
        looks("settings", today, Screen.Destination(Dest.SETTINGS))
        looks("settings-display", today, Screen.Destination(Dest.SETTINGS), Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Display)))
    }

    @Test fun `an open task, Help and a search`() {
        looks("detail", today, Screen.Destination(Dest.TASK, "meeting"))
        shots.shell("bg-help", "nl", false, today, Screen.Destination(HelpFeature.HELP), sample = sample(false))
        shots.shell("bg-search", "nl", true, tasks(), Screen.Destination(Dest.SEARCH, TaskView.All.arg + "\nov"), sample = sample(false))
    }

    @Test fun `the largest text and a phone on its side`() {
        shots.shell("bg-large", "nl", false, tasks(), fontScale = 1.5f, sample = { l -> sample(false)(l).also { t -> t.look.change { it.copy(textSize = TextSize.XL) } } })
        shots.shell("bg-side", "nl", true, tasks(), width = 891, height = 411, sample = sample(false))
    }

    @Test fun `a tablet and a wide window, with the menu over and beside the list`() {
        val home = tasks(TaskView.OneList("Thuis"))
        for (retro in listOf(false, true)) for (night in listOf(false, true)) {
            val look = if (retro) "-retro" else ""
            shots.shell("bg-tablet$look", "nl", night, today, home, width = 800, height = 1100, sample = sample(retro))
            shots.shell("bg-wide$look", "nl", night, today, home, width = 1280, height = 800, sample = sample(retro))
        }
        shots.shell("bg-tablet-drawer", "nl", false, today, home, drawer = DrawerValue.Open, width = 800, height = 1100, sample = sample(false))
        shots.shell("bg-wide-done", "nl", false, today, tasks(TaskView.Done), width = 1280, height = 800, sample = sample(false))
    }
}
