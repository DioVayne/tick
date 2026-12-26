package nl.detussenpartij.tick.screenshots

import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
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
 * The drawer, the bottom bar per screen, the menu of a list, a new list in the drawer, and the bars above a list (an
 * invitation, place alerts that do not work, no connection), made by tapping the app on the made-up household of
 * [ShareServer]. The web app is drawn with the same tasks next to them. Run with
 * `./gradlew :tick:testDebugUnitTest -Pscreenshots`; see ScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class MenuScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private fun home(lang: String) = if (lang == "nl") "Thuis" else "Home"
    private fun work(lang: String) = if (lang == "nl") "Werk" else "Work"
    private val looks = listOf("nl" to false, "nl" to true, "en" to false)

    private fun shot(
        name: String, lang: String, night: Boolean, screen: Screen, open: Boolean = false, fontScale: Float = 1f, width: Int = 411, height: Int = 891, retro: Boolean = false,
        setup: ShareTick.() -> Unit = {}, act: AppStage.(ShareTick) -> Unit = {},
    ) {
        dir.mkdirs()
        val share = ShareTick(lang).apply(setup)
        if (retro) share.tick.look.change { it.copy(palette = "retro") }
        appStage(share.tick, lang, night, fontScale, width, height = height, content = {
            Shell(share.tick.features, remember { BackStack(screen) }, remember { DrawerState(if (open) DrawerValue.Open else DrawerValue.Closed) })
        }) {
            act(share)
            val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
            capture(File(dir, "$name-$lang-${if (night) "dark" else "light"}$font.png"))
        }
    }

    private fun ShareTick.offline() {
        tick.server.offline = true
        runBlocking { tick.repo.refresh() }
    }

    private fun AppStage.hold(name: String) {
        spot(name, last = true).center.let { tap(it.x, it.y, hold = true) }
        settle()
    }

    @Test fun `the drawer`() {
        for ((lang, night) in looks) shot("menu-drawer", lang, night, today, open = true)
        shot("menu-drawer-list", "nl", false, tasks(TaskView.OneList("Thuis")), open = true)
        for (night in listOf(false, true)) shot("menu-drawer-retro", "nl", night, today, open = true, retro = true)
        shot("menu-drawer-narrow", "nl", false, today, open = true, width = 320)
        shot("menu-drawer", "nl", false, today, open = true, fontScale = 1.5f)
        shot("menu-drawer-narrow", "nl", false, today, open = true, width = 320, fontScale = 2f)
    }

    @Test fun `a new list in the drawer, and an empty list with its 0`() {
        for ((lang, night) in looks) {
            shot("menu-newlist", lang, night, today, open = true) { click(s(R.string.ui_new_list_button)) }
            shot("menu-newlist-typed", lang, night, today, open = true) {
                click(s(R.string.ui_new_list_button))
                type(s(R.string.ui_new_list_name), if (lang == "nl") "Tuin" else "Garden")
            }
        }
        shot("menu-empty-list", "nl", false, today, open = true, setup = { offline(); runBlocking { tick.repo.createList("Tuin") } })
    }

    @Test fun `the bottom bar on every screen`() {
        for ((lang, night) in looks) {
            val screens = listOf("today" to today, "list" to tasks(TaskView.OneList(home(lang))), "all" to tasks(), "calendar" to Screen.Destination(CalendarFeature.DEST), "manager" to Screen.Destination(ManagerFeature.DEST))
            for ((name, screen) in screens) shot("menu-bar-$name", lang, night, screen)
        }
    }

    @Test fun `a phone on its side and a tablet`() {
        for ((name, width, height) in listOf(Triple("tablet", 800, 1280), Triple("land", 891, 411), Triple("tablet-land", 1280, 800))) {
            shot("menu-wide-list-$name", "nl", false, tasks(TaskView.OneList("Thuis")), width = width, height = height)
            shot("menu-wide-today-$name", "nl", false, today, width = width, height = height)
            shot("menu-wide-calendar-$name", "nl", false, Screen.Destination(CalendarFeature.DEST), width = width, height = height)
        }
        shot("menu-wide-list-tablet", "nl", true, tasks(TaskView.OneList("Thuis")), width = 800, height = 1280)
        shot("menu-wide-drawer-tablet", "nl", false, today, open = true, width = 800, height = 1280)
        shot("menu-wide-held-tablet-land", "nl", false, today, width = 1280, height = 800) {
            spot("Werk").center.let { tap(it.x, it.y, hold = true) }
            settle()
        }
        shot("menu-wide-today-small", "nl", false, today, width = 640, height = 360, fontScale = 2f)
    }

    @Test fun `the menu of a list`() {
        for ((lang, night) in looks) {
            val list = tasks(TaskView.OneList(home(lang)))
            shot("menu-list", lang, night, list) { click(home(lang)) }
            shot("menu-list-targets", lang, night, list) { click(home(lang)); click(s(R.string.lists_move_tasks)) }
            shot("menu-list-rename", lang, night, list) { click(home(lang)); click(s(R.string.lists_rename)) }
        }
        shot("menu-list", "nl", false, tasks(TaskView.OneList("Thuis")), fontScale = 1.5f) { click("Thuis") }
        val shared = tasks(TaskView.OneList("Boodschappen"))
        shot("menu-list-shared", "nl", false, shared) { click("Boodschappen") }
        shot("menu-list-held", "nl", false, today, open = true) { hold(work("nl")) }
        shot("menu-list-held-rename", "nl", false, today, open = true) { hold(work("nl")); click(s(R.string.lists_rename)) }
    }

    @Test fun `the bars above a list`() {
        for ((lang, night) in looks) {
            shot("menu-invite", lang, night, tasks(TaskView.OneList(home(lang))))
            shot("menu-place", lang, night, tasks(TaskView.OneList(home(lang))), setup = { tick.places = tick.places.copy(background = false) })
            shot("menu-offline", lang, night, tasks(TaskView.OneList(home(lang))), setup = { offline() })
            shot("menu-offline-waiting", lang, night, tasks(TaskView.OneList(home(lang))), setup = { offline(); tick.tick("birthday") })
        }
        for (font in listOf(1f, 2f)) shot("menu-bars-narrow", "nl", false, today, width = 320, fontScale = font, setup = { tick.places = tick.places.copy(background = false, notifications = false) })
    }
}
