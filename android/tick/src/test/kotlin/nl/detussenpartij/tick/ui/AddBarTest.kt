package nl.detussenpartij.tick.ui

import android.content.Context
import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The bar "New task…" above the tasks (`#add` in public/index.html): where it is, what it says and what a tap opens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class AddBarTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun app(tick: SampleTick, screen: Screen, lang: String = "en", width: Int = 411, act: AppStage.() -> Unit) =
        appStage(tick, lang, width = width, content = { CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, BackStack(listOf(screen))) } }, act = act)

    private fun tasks(view: TaskView) = Screen.Destination(Dest.TASKS, view.arg)

    @Test fun `every list one can add to starts with it, and a new task goes there`() {
        val inbox = context.getString(R.string.ui_new_task_placeholder)
        val today = context.getString(R.string.today_add_placeholder)
        for ((screen, says, list) in listOf(
            Triple(tasks(TaskView.All), inbox, "Inbox"),
            Triple(tasks(TaskView.OneList("Inbox")), inbox, "Inbox"),
            Triple(tasks(TaskView.OneList("Work")), context.getString(R.string.sidebar_add_to_list, "Work"), "Work"),
            Triple(Screen.Destination(Dest.TODAY), today, "Inbox"),
        )) {
            val tick = SampleTick("en")
            app(tick, screen) {
                assertTrue("$screen: ${all()}", isButton(says))
                assertTrue(touchSize(says) >= 48f)
                click(says)
                assertTrue("the card says the same: ${all()}", text("New task").isEmpty() && has(says))
                type("New task", "Sort the shed")
                click("Save")
                until("the task") { runBlocking { tick.repo.openTasks.first() }.any { it.title == "Sort the shed" } }
                val made = runBlocking { tick.repo.openTasks.first() }.first { it.title == "Sort the shed" }
                assertEquals(list, made.list)
                assertEquals("from Today it is for today", says == today, made.remindAt != null)
            }
        }
    }

    @Test fun `two quick taps on Save, or two times Enter, add the task once`() {
        for (twice in listOf<AppStage.() -> Unit>({ clickTwice("Save") }, { sendTwice("New task") })) {
            val tick = SampleTick("en")
            app(tick, tasks(TaskView.All)) {
                click(context.getString(R.string.ui_new_task_placeholder))
                type("New task", "Sort the shed")
                twice()
                until("the task") { runBlocking { tick.repo.openTasks.first() }.any { it.title == "Sort the shed" } }
                settle()
                assertEquals(1, runBlocking { tick.repo.openTasks.first() }.count { it.title == "Sort the shed" })
            }
        }
    }

    @Test fun `it is above the first task and scrolls away with the list`() = app(SampleTick("nl"), tasks(TaskView.All), "nl") {
        val says = context.getString(R.string.ui_new_task_placeholder)
        assertTrue(all().toString(), inView(says))
        scroll(900f)
        assertFalse(inView(says))
    }

    @Test fun `not in what was done, the trash or the settings`() {
        val says = context.getString(R.string.ui_new_task_placeholder)
        for (id in listOf(Dest.TASKS to TaskView.Done.arg, Dest.TRASH to null, Dest.SETTINGS to null)) {
            app(SampleTick("en"), Screen.Destination(id.first, id.second)) { assertFalse("$id", has(says)) }
        }
    }

    @Test fun `a search has it until something is typed, and a tap on it closes the search`() {
        val says = context.getString(R.string.ui_new_task_placeholder)
        val field = context.getString(R.string.ui_search)
        val stack = BackStack(listOf(tasks(TaskView.All)))
        val tick = SampleTick("en")
        appStage(tick, "en", content = { Shell(tick.features, stack) }) {
            // The list was scrolled: the card is shown all the same.
            scroll(900f)
            click(field)
            assertTrue("nothing typed yet: ${all()}", inView(says))
            type(field, "parcel")
            assertFalse("${all()}", has(says))
            click(context.getString(R.string.nat_search_clear))
            assertTrue("empty again: ${all()}", inView(says))
            click(says)
            settle()
            assertEquals(listOf(tasks(TaskView.All), Screen.Destination(Dest.ADD, TaskView.All.arg)), stack.screens)
            assertTrue("${all()}", inView("New task"))
            key(KeyEvent.KEYCODE_X)
            assertEquals("x", text("New task").lowercase())
        }
    }

    @Test fun `a search from what was done has none`() = app(SampleTick("en"), tasks(TaskView.Done)) {
        click(context.getString(R.string.ui_search))
        assertFalse("${all()}", has(context.getString(R.string.ui_new_task_placeholder)))
    }

    @Test fun `an empty Tick has it too, and so has a tablet`() {
        val says = context.getString(R.string.ui_new_task_placeholder)
        app(SampleTick("en", empty = true), tasks(TaskView.All)) { assertTrue(all().toString(), inView(says)) }
        app(SampleTick("en"), tasks(TaskView.All), width = 1000) { assertTrue(all().toString(), inView(says)) }
    }

    @Test fun `it is as wide as the rows, right above the first one`() = app(SampleTick("en"), tasks(TaskView.OneList("Home"))) {
        val bar = place(context.getString(R.string.sidebar_add_to_list, "Home"))
        assertEquals("8 dp beside the screen, as a row", listOf(8f, 403f), listOf(bar.left, bar.right).map { kotlin.math.round(it) })
        assertTrue("$bar, ${spot(CALL)}", spot(CALL).top > bar.bottom && spot(CALL).top - bar.bottom < 40f)
    }

    @Test fun `dragging by the dots goes on with the bar, and with the open card, above the rows`() {
        for (card in listOf(false, true)) {
            val tick = SampleTick("en")
            fun order() = runBlocking { tick.repo.openTasks.first() }.filter { it.list == "Home" && it.parentId == null }.sortedBy { it.position }.map { it.id }
            app(tick, tasks(TaskView.OneList("Home"))) {
                assertEquals(listOf("call", "vitamins", "plants", "birthday"), order())
                if (card) {
                    click(context.getString(R.string.sidebar_add_to_list, "Home"))
                    type("New task", "Sort the shed")
                }
                move(DOTS, spot(CALL).center.y, DOTS, spot(PLANTS).center.y + 6f)
                assertEquals("card open: $card", listOf("vitamins", "plants", "call", "birthday"), order())
                // To the top: under the bar, which stays the first.
                move(DOTS, spot(CALL).center.y, DOTS, spot("Take the vitamins").center.y - 12f)
                assertEquals("card open: $card", listOf("call", "vitamins", "plants", "birthday"), order())
                if (card) assertEquals("Sort the shed", text("New task"))
            }
        }
    }

    @Test fun `the tip for a new account points at it`() {
        val says = context.getString(R.string.ui_new_task_placeholder)
        val tick = SampleTick("en", empty = true)
        app(tick, tasks(TaskView.All)) {
            val tip = context.getString(R.string.render_first_task)
            assertTrue("$tip ${all()}", tip.contains("above") && inView(tip))
            assertTrue("the bar is above it", inView(says) && place(says).bottom <= spot(tip).top)
            click(says)
            assertTrue("and so is the card", spot("New task").bottom <= spot(tip).top)
            type("New task", "Sort the shed")
            click("Save")
            until("the task") { has("Sort the shed") }
            assertFalse(has(tip))
            assertTrue("the next tip: ${all()}", has(context.getString(R.string.render_tip_open_task)))
        }
    }

    private companion object {
        const val CALL = "Call Sanne about the weekend"
        const val PLANTS = "Water the plants"

        /** The middle of the dots: 8 dp beside the list and 13 in the card. */
        const val DOTS = 21f
    }
}
