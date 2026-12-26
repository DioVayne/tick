package nl.detussenpartij.tick.ui

import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The first steps of a new account, and an emptied list (`emptyText` and the first tip in public/render.js). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstTaskTest {
    private val all = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    @Test fun `a new account gets a tip for its first task, then one about reminders until it opens a task`() {
        val tick = SampleTick("en", empty = true)
        appStage(tick, content = { Shell(tick.features, BackStack(listOf(all))) }) {
            assertTrue("${all()}", has(FIRST))
            assertFalse(has(PARTY))
            runBlocking { tick.repo.addTask("Buy milk") }
            settle()
            assertFalse(has(FIRST))
            assertTrue("${all()}", has(REMINDER))
            runBlocking { tick.repo.taskOpened() }
            settle()
            assertFalse(has(REMINDER))
            assertTrue(has("Buy milk"))
        }
    }

    @Test fun `opening the task from the list ends the tip`() {
        val tick = SampleTick("en", empty = true)
        runBlocking { tick.repo.addTask("Buy milk") }
        val stack = BackStack(listOf(all))
        appStage(tick, content = { Shell(tick.features, stack) }) {
            assertTrue(has(REMINDER))
            click("Buy milk")
            settle()
            stack.pop()
            settle()
            assertTrue("${all()}", has("Buy milk"))
            assertFalse(has(REMINDER))
        }
    }

    @Test fun `a list that was emptied has its party`() {
        val tick = SampleTick("en", empty = true)
        runBlocking {
            val id = tick.repo.addTask("Buy milk")!!
            tick.repo.deleteTask(id)
        }
        appStage(tick, content = { Shell(tick.features, BackStack(listOf(all))) }) {
            assertTrue("${all()}", has(PARTY))
            assertFalse(has(REMINDER))
        }
    }

    private companion object {
        const val FIRST = "Type your first task above, for example Buy milk."
        const val REMINDER = "Tip: open your task to set a reminder."
        const val PARTY = "Nothing to do. 🎉"
    }
}
