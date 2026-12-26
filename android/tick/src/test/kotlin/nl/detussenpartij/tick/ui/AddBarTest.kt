package nl.detussenpartij.tick.ui

import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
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
        appStage(tick, lang, width = width, content = { Shell(tick.features, BackStack(listOf(screen))) }, act = act)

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

    @Test fun `not in what was done, the trash, the settings or a search`() {
        val says = context.getString(R.string.ui_new_task_placeholder)
        for (id in listOf(Dest.TASKS to TaskView.Done.arg, Dest.TRASH to null, Dest.SEARCH to null, Dest.SETTINGS to null)) {
            app(SampleTick("en"), Screen.Destination(id.first, id.second)) { assertFalse("$id", has(says)) }
        }
    }

    @Test fun `an empty Tick has it too, and so has a tablet`() {
        val says = context.getString(R.string.ui_new_task_placeholder)
        app(SampleTick("en", empty = true), tasks(TaskView.All)) { assertTrue(all().toString(), inView(says)) }
        app(SampleTick("en"), tasks(TaskView.All), width = 1000) { assertTrue(all().toString(), inView(says)) }
    }
}
