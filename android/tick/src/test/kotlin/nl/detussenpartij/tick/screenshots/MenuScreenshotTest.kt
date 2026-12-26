package nl.detussenpartij.tick.screenshots

import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.background.BackgroundFeature
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.help.HelpFeature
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
            CompositionLocalProvider(LocalListActions provides share.tick.listActions) {
                Shell(share.tick.features, remember { BackStack(screen) }, remember { DrawerState(if (open) DrawerValue.Open else DrawerValue.Closed) })
            }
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

    /** Three more lists of your own: six in all. */
    private fun ShareTick.sixLists(lang: String) {
        offline()
        for (name in if (lang == "nl") listOf("Tuin", "Vakantie", "Verjaardagen") else listOf("Garden", "Holiday", "Birthdays")) runBlocking { tick.repo.createList(name) }
    }

    @Test fun `the whole menu with six lists of your own on a phone of 412 x 819`() {
        for ((lang, night) in looks) shot("menu-drawer-six", lang, night, tasks(), open = true, width = 412, height = 819, setup = { sixLists(lang) })
    }

    @Test fun `the name of a new list above the keyboard, with six lists`() {
        for ((name, width, height) in listOf(Triple("phone", 412, 819), Triple("land", 891, 411), Triple("tablet", 1280, 800))) {
            shot("menu-keyboard-$name", "nl", false, tasks(), open = width < 1024, width = width, height = height, setup = { sixLists("nl") }) {
                click(s(R.string.ui_new_list_button))
                keyboard(height * 0.45f)
            }
        }
    }

    @Test fun `help, the trash, an empty search and a round of Tidy up, with their bars`() {
        for ((lang, night) in looks) {
            shot("menu-help", lang, night, Screen.Destination(HelpFeature.HELP))
            shot("menu-trash", lang, night, Screen.Destination(Dest.TRASH))
            shot("menu-search", lang, night, tasks(TaskView.OneList(home(lang)))) { click(s(R.string.ui_search)) }
            round("menu-round", lang, night)
        }
    }

    @Test fun `the same with large text and with a photo behind them`() {
        shot("menu-help", "nl", false, Screen.Destination(HelpFeature.HELP), fontScale = 1.5f)
        shot("menu-drawer-six", "nl", false, tasks(), open = true, width = 412, height = 819, fontScale = 1.5f, setup = { sixLists("nl") })
        round("menu-round", "nl", false, fontScale = 1.5f)
        for (night in listOf(false, true)) {
            round("menu-round-photo", "nl", night, photo = true)
            photo("menu-trash-search-photo", night, Screen.Destination(Dest.TRASH)) { click(s(R.string.ui_search)); type(s(R.string.ui_search), "ver") }
            photo("menu-help-photo", night, Screen.Destination(HelpFeature.HELP))
        }
    }

    @Test fun `a phone on its side with a camera in the screen, the name of a list there, and the switch in the menu`() {
        photo("menu-notch-photo", false, tasks(), width = 800, height = 360) { notch(48f) }
        shot("menu-rename-land", "nl", false, tasks(TaskView.OneList("Thuis")), width = 640, height = 360) { click("Thuis"); click(s(R.string.lists_rename)) }
        for (lang in listOf("nl", "en")) shot("menu-switch-beside", lang, false, tasks(), width = 1280, height = 800)
    }

    /** With the invented photo of [BackgroundSample] behind the app. */
    private fun photo(name: String, night: Boolean, screen: Screen, width: Int = 411, height: Int = 891, act: AppStage.() -> Unit = {}) {
        BackgroundFeature.root(RuntimeEnvironment.getApplication().filesDir).deleteRecursively()
        val tick = BackgroundSample.tick("nl").first
        appStage(tick, "nl", night, width = width, height = height, content = {
            Shell(tick.features, remember { BackStack(screen) }, remember { DrawerState(DrawerValue.Closed) })
        }) {
            settle()
            act()
            capture(File(dir, "$name-nl-${if (night) "dark" else "light"}.png"))
        }
    }

    /** The first card of a round, on the tasks of [PlanTick] (the household of [ShareTick] has nothing old). */
    private fun round(name: String, lang: String, night: Boolean, fontScale: Float = 1f, width: Int = 411, height: Int = 891, photo: Boolean = false) {
        if (photo) BackgroundFeature.root(RuntimeEnvironment.getApplication().filesDir).deleteRecursively()
        val tick = if (!photo) PlanTick(lang).tick else SampleTick(lang, wrap = { BackgroundServer(PlanServer(it, lang)) }, kind = Account.KIND_APP).also { tick ->
            tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })
        }
        appStage(tick, lang, night, fontScale, width, height = height, content = {
            Shell(tick.features, remember { BackStack(Screen.Destination(ManagerFeature.DEST)) }, remember { DrawerState(DrawerValue.Closed) })
        }) {
            click(s(R.string.mgr_start))
            capture(File(dir, "$name-$lang-${if (night) "dark" else "light"}${if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"}.png"))
        }
    }
}
