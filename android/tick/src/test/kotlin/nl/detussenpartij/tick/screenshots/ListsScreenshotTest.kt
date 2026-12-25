package nl.detussenpartij.tick.screenshots

import androidx.compose.material3.DrawerValue
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.RowPeek
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.lists.ListMenu
import nl.detussenpartij.tick.feature.lists.MenuStep
import nl.detussenpartij.tick.feature.lists.NewList
import nl.detussenpartij.tick.feature.lists.PickList
import nl.detussenpartij.tick.ui.Screen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The screens around the lists (feature `lists` and the gestures of a row), drawn as [ScreenshotTest] draws the
 * others: the menu of a list and its questions, a new list, the list picker, a row half-way a swipe and one that is
 * being dragged, searching, and the trash. Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ListsScreenshotTest {
    private val shots = ScreenshotTest()

    private val today = Screen.Destination(Dest.TODAY)
    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private fun home(lang: String) = if (lang == "nl") "Thuis" else "Home"
    private fun work(lang: String) = if (lang == "nl") "Werk" else "Work"
    private fun list(lang: String) = tasks(TaskView.OneList(home(lang)))
    private val trash = Screen.Destination(Dest.TRASH)
    private fun search(view: TaskView = TaskView.All, typed: String = "") = Screen.Destination(Dest.SEARCH, if (typed.isEmpty()) view.arg else view.arg + "\n" + typed)
    private val looks = listOf("nl" to false, "en" to true)

    // ---------- the drawer and the top bar ----------

    @Test fun `the drawer with New list and the trash, and a list with its menu behind the dots`() {
        shots.shell("lists-drawer", "nl", false, today, drawer = DrawerValue.Open)
        shots.shell("lists-drawer", "en", true, today, drawer = DrawerValue.Open)
        shots.shell("lists-drawer", "en", false, today, drawer = DrawerValue.Open, fontScale = 1.5f)
        shots.shell("lists-topbar", "en", false, list("en"), fontScale = 1.5f)
    }

    // ---------- the menu of a list ----------

    @Test fun `the menu of a list`() = shots.everyLook { lang, night ->
        shots.shell("list-menu", lang, night, list(lang), Screen.Destination(Dest.LIST_MENU, home(lang)))
    }

    @Test fun `the menu of a list, large text`() {
        shots.shell("list-menu", "nl", false, list("nl"), Screen.Destination(Dest.LIST_MENU, "Thuis"), fontScale = 1.5f)
    }

    @Test fun `the lists the tasks can move to`() {
        for ((lang, night) in looks) shots.shell("list-menu-targets", lang, night, list(lang), over = { ListMenu(home(lang), MenuStep.TARGETS) })
    }

    @Test fun `a new name for a list`() {
        shots.everyLook { lang, night -> shots.shell("list-rename", lang, night, list(lang), over = { ListMenu(home(lang), MenuStep.RENAME) }) }
        shots.shell("list-rename", "nl", false, list("nl"), fontScale = 1.5f, over = { ListMenu("Thuis", MenuStep.RENAME) })
    }

    @Test fun `a name that another list has, and moving the tasks to another list`() {
        for ((lang, night) in looks) {
            shots.shell("list-merge", lang, night, list(lang), over = { ListMenu(home(lang), MenuStep.MERGE, startTarget = work(lang)) })
            shots.shell("list-move", lang, night, list(lang), over = { ListMenu(home(lang), MenuStep.MOVE, startTarget = work(lang)) })
        }
    }

    @Test fun `deleting a list`() {
        shots.everyLook { lang, night -> shots.shell("list-delete", lang, night, list(lang), over = { ListMenu(home(lang), MenuStep.DELETE) }) }
        shots.shell("list-delete", "nl", false, list("nl"), fontScale = 1.5f, over = { ListMenu("Thuis", MenuStep.DELETE) })
    }

    @Test fun `clearing what is done in a list`() {
        for ((lang, night) in looks) shots.shell("list-clear", lang, night, list(lang), over = { ListMenu(home(lang), MenuStep.CLEAR) })
    }

    @Test fun `a new list`() {
        for ((lang, night) in looks) shots.shell("list-new", lang, night, today, Screen.Destination(Dest.NEW_LIST))
        shots.shell("list-new-typed", "en", false, today, over = { NewList(typed = "Garden") })
    }

    // ---------- the list picker ----------

    @Test fun `the list picker for a task`() {
        shots.everyLook { lang, night -> shots.shell("list-picker", lang, night, tasks(), Screen.Destination(Dest.PICK_LIST, "birthday")) }
        shots.shell("list-picker", "nl", false, tasks(), Screen.Destination(Dest.PICK_LIST, "birthday"), fontScale = 1.5f)
        shots.shell("list-picker-new", "en", false, tasks(), over = { PickList("birthday", naming = true) })
    }

    // ---------- a row: swipe, drag, Undo ----------

    @Test fun `a row half-way a swipe, to the left and to the right`() = shots.everyLook { lang, night ->
        shots.shell("swipe", lang, night, tasks(), peek = RowPeek(swipe = mapOf("bill" to -0.5f, "parcel" to 0.5f, "milk" to -0.2f, "passport" to 0.2f)))
    }

    @Test fun `a row that is being dragged`() {
        for ((lang, night) in looks + ("en" to false)) {
            shots.shell("drag", lang, night, tasks(), peek = RowPeek(lifted = "parcel", liftedBy = 34.dp))
        }
        shots.shell("drag-sub", "en", false, tasks(), peek = RowPeek(lifted = "bread", liftedBy = (-26).dp))
    }

    @Test fun `deleted and moved, with Undo`() {
        for ((lang, night) in looks) {
            shots.shell("swipe-undo", lang, night, tasks()) { tick ->
                tick.listActions.delete(tick.task("parcel"))
                tick.listActions.move(tick.task("birthday"), work(lang))
            }
        }
        shots.shell("swipe-undo", "en", false, tasks(), fontScale = 1.5f) { tick ->
            tick.tick("bill")
            tick.listActions.delete(tick.task("parcel"))
            tick.listActions.move(tick.task("birthday"), "Work")
        }
    }

    // ---------- searching ----------

    @Test fun `search, before anything is typed`() {
        shots.shell("search-start", "nl", false, tasks(), search())
        shots.shell("search-start", "en", true, tasks(), search())
    }

    @Test fun `search with open tasks and the Completed block`() {
        shots.everyLook { lang, night -> shots.shell("search-results", lang, night, tasks(), search(TaskView.All, if (lang == "nl") "sturen" else "send")) }
        shots.shell("search-results", "en", false, tasks(), search(TaskView.All, "send"), fontScale = 1.5f)
    }

    @Test fun `search in one list, a subtask that brings its parent, and from Today`() {
        shots.shell("search-list", "en", false, list("en"), search(TaskView.OneList("Home"), "the"))
        shots.shell("search-sub", "nl", false, tasks(), search(TaskView.All, "brood"))
        shots.shell("search-today", "en", true, today, search(TaskView.Today, "the"))
    }

    @Test fun `search that finds nothing`() {
        for ((lang, night) in looks) shots.shell("search-empty", lang, night, tasks(), search(TaskView.All, "zebra"))
    }

    @Test fun `search without a connection, and when the server fails`() {
        shots.shell("search-offline", "en", false, tasks(), search(TaskView.All, "the"), sample = { lang -> SampleTick(lang).also { it.server.offline = true } })
        shots.shell("search-offline-none", "nl", false, tasks(), search(TaskView.All, "zebra"), sample = { lang -> SampleTick(lang).also { it.server.offline = true } })
        shots.shell("search-failed", "nl", false, tasks(), search(TaskView.All, "de"), sample = { lang -> SampleTick(lang).also { it.server.searchFails = true } })
        shots.shell("search-failed", "en", true, tasks(), search(TaskView.All, "the"), sample = { lang -> SampleTick(lang).also { it.server.searchFails = true } })
    }

    // ---------- the trash ----------

    @Test fun `the trash`() {
        shots.everyLook { lang, night -> shots.shell("trash", lang, night, today, trash) }
        shots.shell("trash", "nl", false, today, trash, fontScale = 1.5f)
    }

    @Test fun `the trash when it is empty, and without a connection`() {
        shots.shell("trash-empty", "nl", false, today, trash, sample = { SampleTick(it, empty = true) })
        shots.shell("trash-empty", "en", true, today, trash, sample = { SampleTick(it, empty = true) })
        shots.shell("trash-offline", "en", false, today, trash, sample = { lang -> SampleTick(lang).also { it.server.offline = true } })
    }
}
