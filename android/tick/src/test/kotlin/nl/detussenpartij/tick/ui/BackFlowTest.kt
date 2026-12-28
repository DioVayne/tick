package nl.detussenpartij.tick.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.help.HelpFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Where Back goes from the screens of the bottom bar and the drawer, as in the web app (`#side` in public/app.js,
 * `pageStep`, `jumpToList` in public/sidebar.js): Today, Completed and the trash are one step in front of the list you
 * came from, a page (the Calendar, Tidy up, Help, Settings) one step in front of that, and from a list Back leaves the app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackFlowTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private fun list(view: TaskView) = Screen.Destination(Dest.TASKS, view.arg)
    private val all = list(TaskView.All)
    private val home = list(TaskView.OneList("Home"))
    private val work = list(TaskView.OneList("Work"))
    private val done = list(TaskView.Done)
    private val trash = Screen.Destination(Dest.TRASH)
    private val calendar = Screen.Destination(CalendarFeature.DEST)
    private val tidy = Screen.Destination(ManagerFeature.DEST)
    private val help = Screen.Destination(HelpFeature.HELP)
    private val settings = Screen.Destination(Dest.SETTINGS)

    private fun app(vararg screens: Screen, width: Int = 411, height: Int = 891, act: AppStage.(() -> BackStack) -> Unit) {
        val tick = SampleTick("en")
        lateinit var stack: BackStack
        appStage(tick, width = width, height = height, content = {
            stack = rememberSaveable(saver = BackStack.Saver) { BackStack(screens.toList()) }
            CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, stack) }
        }) { act { stack } }
    }

    /** The row of the drawer; it is drawn after the screen, so it is the last one that says so. */
    private fun AppStage.menu(id: Int) = click(s(id), last = true)
    private fun AppStage.menu(list: String) = click(list, last = true)

    /** Back all the way, and what is on the screen then; the last one is where Back leaves the app. */
    private fun AppStage.way(stack: () -> BackStack): List<Screen> = buildList {
        add(stack().current)
        while (stack().canGoBack) {
            back()
            add(stack().current)
            check(size < 60)
        }
    }

    @Test fun `from Today, Completed and the trash Back goes to the list you came from`() {
        app(work) { stack ->
            click(all().first { it.startsWith(s(R.string.bb_today) + ":") })
            assertEquals(listOf(today, work), way(stack))
        }
        for ((row, screen) in listOf(R.string.ui_completed to done, R.string.ui_trash to trash, R.string.bb_today to today)) app(home) { stack ->
            menu(row)
            assertEquals(listOf(screen, home), way(stack))
        }
    }

    @Test fun `these three take each other's place, so Back is one step`() = app(home) { stack ->
        repeat(20) {
            menu(R.string.bb_today)
            menu(R.string.ui_completed)
            menu(R.string.ui_trash)
        }
        assertEquals(listOf(trash, home), way(stack))
    }

    @Test fun `a list is where the app starts from, so Back leaves the app`() = app(home) { stack ->
        menu(R.string.bb_today)
        menu("Work")
        assertEquals(listOf(work), stack().screens)
        // "Tasks" on Today goes to the list that was there.
        menu(R.string.bb_today)
        click(s(R.string.bb_tasks))
        assertEquals(listOf(work), stack().screens)
    }

    @Test fun `a page stands in front of what was there, also in front of Completed`() {
        for ((row, screen) in listOf(R.string.cal_title to calendar, R.string.help_title to help, R.string.set_title to settings)) app(work) { stack ->
            menu(R.string.ui_completed)
            menu(row)
            assertEquals(listOf(screen, done, work), way(stack))
        }
        app(work) { stack ->
            menu(R.string.bb_today)
            click(all().first { it.startsWith(s(R.string.bb_manager)) })
            assertEquals(listOf(tidy, today, work), way(stack))
        }
    }

    @Test fun `one page takes the place of the other`() = app(work) { stack ->
        repeat(20) {
            menu(R.string.cal_title)
            menu(R.string.set_title)
            menu(R.string.help_title)
        }
        assertEquals(listOf(help, work), way(stack))
        menu(R.string.cal_title)
        menu(R.string.ui_trash)
        assertEquals("the page goes, the trash stands in front of the list", listOf(trash, work), way(stack))
    }

    @Test fun `the list behind the name of a list on a row is a step of its own`() = app(all) { stack ->
        menu(R.string.bb_today)
        click("Home") // the name on a row; the row of the menu says its number too
        assertEquals(listOf(home, today, all), stack().screens.reversed())
        back()
        assertEquals(today, stack().current)
        click("Home") // the name on a row; the row of the menu says its number too
        menu(R.string.ui_completed)
        assertEquals("chosen in the menu: the steps on the way go", listOf(done, all), way(stack))
    }

    @Test fun `a new task that is being typed is still there after a page`() = app(home) { stack ->
        for (row in listOf(R.string.cal_title, R.string.help_title, R.string.set_title)) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Sort the shed")
            menu(row)
            back()
            assertEquals("Sort the shed", text(s(R.string.ui_new_task)))
            click(s(R.string.dialog_cancel))
            assertEquals(home, stack().current)
        }
    }

    @Test fun `turning the phone and a stopped app keep the way back`() = app(work) { stack ->
        menu(R.string.ui_completed)
        menu(R.string.cal_title)
        turn(891)
        assertEquals(listOf(calendar, done, work), way(stack))
        assertFalse(stack().canGoBack)
    }

    @Test fun `on a wide screen the switch and the menu beside it do the same`() = app(work, width = 1280, height = 800) { stack ->
        click(all().first { it.startsWith(s(R.string.bb_today) + ":") })
        assertEquals(today, stack().current)
        menu(R.string.ui_completed)
        assertEquals(listOf(done, work), way(stack))
        assertTrue(stack().screens == listOf(work))
    }
}
