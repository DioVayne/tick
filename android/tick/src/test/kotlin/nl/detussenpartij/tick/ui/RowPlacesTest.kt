package nl.detussenpartij.tick.ui

import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.RowServer
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a task row shows on each screen, as `taskItem` in public/render.js: with every mark a task can have ([RowServer]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RowPlacesTest {
    private fun app(screen: Screen, act: AppStage.() -> Unit) {
        val tick = SampleTick("en", wrap = { RowServer(it, "en") })
        runBlocking { tick.repo.sharing.refresh() }
        tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })
        val stack = BackStack(listOf(screen))
        appStage(tick, content = { CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, stack) } }, act = act)
    }

    private fun tasks(view: TaskView) = Screen.Destination(Dest.TASKS, view.arg)

    @Test fun `a list has room for the handle, Today, a search and Completed do not`() {
        val left = HashMap<String, Float>()
        app(tasks(TaskView.All)) { left["all"] = spot("Call Sanne").left }
        app(tasks(TaskView.OneList("Home"))) { left["list"] = spot("Call Sanne").left }
        app(Screen.Destination(Dest.TODAY)) { left["today"] = spot("Call Sanne").left }
        app(Screen.Destination(Dest.SEARCH, TaskView.All.arg + "\nsanne")) { left["search"] = spot("Call Sanne").left }
        app(tasks(TaskView.Done)) { left["done"] = spot("Book the holiday").left }
        assertEquals(left["all"]!!, left["list"]!!, 0.1f)
        // The star of a task for today stands before its title, but not in Today itself.
        assertEquals("the same edge as the search, without the star", left["done"]!!, left["today"]!!, 0.1f)
        assertEquals("the handle takes 23 dp", 23.1f, left["all"]!! - left["search"]!!, 0.6f)
    }

    @Test fun `the name of the list is not repeated in the list itself, nor on a subtask`() {
        app(tasks(TaskView.All)) { assertTrue(isButton("Home")) }
        app(tasks(TaskView.OneList("Home"))) {
            assertTrue(inView("Prepare the trip"))
            assertEquals("only the title of the list: ${all()}", 1, tappable("Home"))
        }
    }

    @Test fun `the first line of the notes is there, and who shares, takes on or did a copy`() {
        app(tasks(TaskView.All)) {
            assertTrue("${all()}", has("The passports are in the drawer") && has("About the weekend"))
            assertFalse("one line", all().any { "Tickets on the phone" in it })
            val row = listOf("Wed, 9 Jan, 09:30", "Takes ±15 min · estimated", "About the weekend").map { spot(it) }
            for ((a, b) in row.zipWithNext()) {
                assertEquals("on one line", a.center.y, b.center.y, 0.6f)
                assertTrue("the time, how long it takes, the notes", a.right < b.left)
            }
        }
    }

    @Test fun `a subtask says how long it takes under its title`() = app(tasks(TaskView.All)) {
        val title = spot("Find the suitcases")
        val length = spot("Takes ±10 min · estimated")
        assertTrue("$title $length", length.top >= title.center.y && length.left >= title.left - 4f)
    }

    @Test fun `a completed task keeps its clip and its notes`() = app(tasks(TaskView.Done)) {
        assertTrue("${all()}", has("1 attachment(s)") && has("Ask about the bill"))
    }
}
