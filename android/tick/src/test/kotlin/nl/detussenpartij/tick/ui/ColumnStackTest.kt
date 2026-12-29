package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.core.nav.AddOnDay
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The back stack while the open task stands beside the list, in the third column; without a screen. */
class ColumnStackTest {
    private val all = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val home = Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)
    private val add = Screen.Destination(Dest.ADD, TaskView.All.arg)
    private val calendar = Screen.Destination(CalendarFeature.DEST)
    private val settings = Screen.Destination(Dest.SETTINGS)
    private val account = Screen.Destination(Dest.SETTINGS, ShellNav.ACCOUNT)
    private val round = Screen.Destination(ManagerFeature.ROUND)
    private fun task(id: String) = Screen.Destination(Dest.TASK, id)
    private val beside = { it: Screen.Destination -> it.id == Dest.TASK }

    private fun stack(vararg screens: Screen, own: Screen.Destination = all, act: BesideNavigator.(BackStack) -> Unit): List<Screen> =
        BackStack(screens.toList()).also { BesideNavigator(it, own) { id -> id == Dest.TASK }.act(it) }.screens

    @Test fun `another task takes the place of the open one, with the subtasks opened from it`() {
        assertEquals(listOf(all, task("b")), stack(all, task("a")) { open(Dest.TASK, "b") })
        assertEquals(listOf(all, task("b")), stack(all, task("a"), task("sub")) { open(Dest.TASK, "b") })
        assertEquals(listOf(all, add, task("b")), stack(all, task("a"), add) { open(Dest.TASK, "b") })
        assertEquals("the one that is open stays", listOf(all, task("a"), add), stack(all, task("a"), add) { open(Dest.TASK, "a") })
    }

    @Test fun `another list closes the task, a page does not`() {
        assertEquals(listOf(all, home), stack(all, task("a")) { open(home.id, home.arg) })
        assertEquals(listOf(all, task("a")), stack(all, task("a")) { open(all.id, all.arg) })
        assertEquals(listOf(all, task("a"), settings), stack(all, task("a")) { open(Dest.SETTINGS) })
    }

    @Test fun `going back closes the screen itself, never the task beside it`() {
        assertEquals(listOf(all, task("a")), stack(all, settings, task("a"), own = settings) { assertTrue(back()) })
    }

    @Test fun `a page takes the place of another page and keeps the task`() {
        fun page(vararg screens: Screen, to: Screen.Destination) = BackStack(screens.toList()).also { ShellNav.openPage(it, to, beside) }.screens
        assertEquals(listOf(all, task("a"), calendar), page(all, task("a"), to = calendar))
        assertEquals(listOf(all, task("a"), calendar), page(all, settings, task("a"), to = calendar))
        assertEquals(listOf(all, task("a"), add, calendar), page(all, task("a"), add, to = calendar))
        assertEquals(listOf(all, add, task("a"), calendar), page(all, add, task("a"), to = calendar))
        assertEquals(listOf(all, task("a"), settings), page(all, Screen.Destination(ManagerFeature.DEST), round, task("a"), to = settings))
        // Settings lies on the page that is there, so back leads to it; a sheet is no such page.
        fun over(vararg screens: Screen, to: Screen.Destination = settings) = BackStack(screens.toList()).also { ShellNav.openPage(it, to, beside) { screen -> screen == calendar } }.screens
        assertEquals(listOf(all, calendar, task("a"), settings), over(all, calendar, task("a")))
        assertEquals(listOf(all, settings), over(all, Screen.Destination(Dest.LIST_MENU, "Home")))
        assertEquals(listOf(all, calendar, settings, account), over(all, calendar, settings, to = account))
        assertEquals("what was opened out of Settings goes", listOf(all, settings), over(all, account, calendar))
        assertEquals("another page takes its place", listOf(all, calendar), over(all, calendar, settings, to = calendar))
        assertEquals(listOf(all, task("a"), settings, account), page(all, settings, task("a"), to = account))
        // The Calendar opened for an appointment does not lie on itself: one step back closes it.
        val on = Screen.Destination(CalendarFeature.DEST, AddOnDay.arg(java.time.LocalDate.of(2030, 1, 9)))
        assertEquals(listOf(all, on), page(all, calendar, to = on))
    }

    @Test fun `the card with something in it stands on the list that is shown last, under a page and a task`() {
        fun card(vararg screens: Screen.Destination, filled: Boolean = true, quiet: Boolean = false) = ShellNav.withCard(screens.toList(), filled, quiet)
        val today = Screen.Destination(Dest.TODAY)
        val onHome = Screen.Destination(Dest.ADD, home.arg)
        val onToday = Screen.Destination(Dest.ADD, TaskView.Today.arg)
        assertEquals("it goes along", listOf(home, onHome), card(home))
        assertEquals(listOf(all, today, onToday), card(all, add, today))
        assertEquals("under a page", listOf(home, onHome, settings), card(home, settings))
        assertEquals("where it was opened", listOf(home, task("a"), onHome), card(home, task("a"), onHome))
        val drive = Screen.Destination("drive")
        assertEquals("a sheet over driving mode stays", listOf(all, drive, add), card(all, drive, add))
        assertEquals("there is one", listOf(all, drive, add), card(all, add, drive, add))
        assertEquals("without a list there is no place for it", listOf(settings), card(settings))
        assertEquals("nothing in it: only the one that was opened", listOf(home), card(home, filled = false))
        assertEquals(listOf(home, onHome), card(home, onHome, filled = false))
        assertEquals("emptied elsewhere", listOf(home, settings), card(home, onHome, settings, filled = false, quiet = true))
    }

    @Test fun `the gear goes back to the list of Settings and keeps the task`() {
        fun gear(vararg screens: Screen) = BackStack(screens.toList()).also { ShellNav.openSettings(it, beside) }.screens
        assertEquals(listOf(all, task("a"), settings), gear(all, task("a")))
        assertEquals(listOf(all, settings, task("a")), gear(all, settings, account, task("a")))
        // Under 1024 dp nothing stands beside the list: a page takes the task along, as it did.
        assertEquals(listOf(all, settings), BackStack(listOf(all, settings, task("a"))).also { ShellNav.openSettings(it) }.screens)
        assertEquals(listOf(all, calendar), BackStack(listOf(all, task("a"))).also { ShellNav.openPage(it, calendar) }.screens)
    }
}
