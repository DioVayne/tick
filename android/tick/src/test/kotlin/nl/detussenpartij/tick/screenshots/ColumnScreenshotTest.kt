package nl.detussenpartij.tick.screenshots

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.background.BackgroundFeature
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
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
import java.io.File

/**
 * A list with and without an open task where the window is wide: a phone on its side and a tablet held upright (the
 * task takes the whole window, as in the web app), and a tablet on its side (the third column: the open task, else the
 * appointments of today). Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`; see ScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ColumnScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val list = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val task = Screen.Destination(Dest.TASK, "meeting")
    private val sizes = listOf(Triple("land", 891, 411), Triple("tablet800", 800, 1280), Triple("tablet1280", 1280, 800))

    private fun shot(name: String, lang: String, night: Boolean, width: Int, height: Int, vararg screens: Screen, tick: SampleTick = PlanTick(lang, kind = Account.KIND_APP).tick, font: Float = 1f, act: AppStage.() -> Unit = {}) {
        dir.mkdirs()
        appStage(tick, lang, night, font, width, height = height, content = {
            CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, remember { BackStack(screens.toList()) }) }
        }) {
            act()
            capture(File(dir, "column-$name-$lang-${if (night) "dark" else "light"}.png"))
        }
    }

    /** The linked calendars, with the invented photo of [BackgroundSample] behind the app. */
    private fun photo(lang: String): SampleTick {
        BackgroundFeature.root(RuntimeEnvironment.getApplication().filesDir).deleteRecursively()
        val tick = SampleTick(lang, wrap = { BackgroundServer(PlanServer(it, lang)) }, kind = Account.KIND_APP)
        tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })
        runBlocking { tick.repo.calendars.refresh() }
        return tick
    }

    @Test fun `a list and an open task on every width`() {
        for ((name, width, height) in sizes) for (night in listOf(false, true)) {
            shot("list-$name", "nl", night, width, height, list)
            shot("task-$name", "nl", night, width, height, list, task)
        }
        shot("list-tablet1280", "en", false, 1280, 800, list)
        shot("task-tablet1280", "en", false, 1280, 800, list, task)
        shot("task-land", "en", false, 891, 411, list, task)
    }

    @Test fun `the narrowest window with three columns, and large letters`() {
        shot("list-1024", "nl", false, 1024, 768, list)
        shot("task-1024", "nl", false, 1024, 768, list, task)
        shot("month-1024", "nl", false, 1024, 768, Screen.Destination(CalendarFeature.DEST))
        shot("settings-1024", "nl", false, 1024, 768, Screen.Destination(Dest.SETTINGS))
        shot("list-large", "nl", false, 1280, 800, list, font = 1.5f)
        shot("task-large", "nl", false, 1280, 800, list, task, font = 1.5f)
        shot("list-1024-huge", "nl", false, 1024, 768, list, font = 2f)
    }

    @Test fun `the pages next to the column`() {
        for ((name, id) in listOf("calendar" to CalendarFeature.DEST, "manager" to ManagerFeature.DEST, "settings" to Dest.SETTINGS)) {
            shot("$name-tablet1280", "nl", false, 1280, 800, Screen.Destination(id))
        }
    }

    @Test fun `without a linked calendar, and without anything`() {
        for (night in listOf(false, true)) shot("manager-card", "nl", night, 1280, 800, list, tick = PlanTick("nl") { linked = false }.tick)
        shot("pick", "nl", false, 1280, 800, list, tick = PlanTick("nl") { linked = false; tickmanager = false }.tick)
    }

    @Test fun `with a photo behind it`() {
        for ((name, width, height) in sizes) for (night in listOf(false, true)) shot("photo-task-$name", "nl", night, width, height, list, task, tick = photo("nl"))
        for (night in listOf(false, true)) shot("photo-list-tablet1280", "nl", night, 1280, 800, list, tick = photo("nl"))
    }

    @Test fun `what opens from the task lies over the whole window`() {
        for (night in listOf(false, true)) shot("task-when-tablet1280", "nl", night, 1280, 800, list, Screen.Destination(Dest.TASK, "shopping")) { click(s(R.string.add_when)) }
    }

    @Test fun `with the keyboard up`() {
        shot("task-keyboard-land", "nl", false, 891, 411, list, task) { keyboard(200f) }
        shot("task-keyboard-tablet1280", "nl", false, 1280, 800, list, task) { keyboard(330f) }
    }
}
