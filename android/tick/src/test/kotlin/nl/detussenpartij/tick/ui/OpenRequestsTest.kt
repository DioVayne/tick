package nl.detussenpartij.tick.ui

import android.app.Application
import android.content.Intent
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.tasklist.TaskView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the widget and the app shortcuts ask of the shell through the launcher activity's intent ([OpenRequests]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class OpenRequestsTest {
    @After fun tearDown() {
        OpenRequests.request.value?.let { OpenRequests.done(it) }
        OpenRequests.task.value?.let { OpenRequests.opened(it) }
    }

    private fun intent(list: String? = null, screen: String? = null, task: String? = null) = Intent().apply {
        if (list != null) putExtra(Notices.EXTRA_LIST, list)
        if (screen != null) putExtra(Notices.EXTRA_SCREEN, screen)
        if (task != null) putExtra(Notices.EXTRA_TASK, task)
    }

    @Test fun `the extras have the names the widget and the notifications use`() {
        assertEquals("tick.open.task", Notices.EXTRA_TASK)
        assertEquals("tick.open.list", Notices.EXTRA_LIST)
        assertEquals("tick.open.screen", Notices.EXTRA_SCREEN)
    }

    @Test fun `a widget names its view as it keeps it, a list, Today or everything`() {
        assertEquals(TaskView.OneList("Home"), OpenRequests.view("Home"))
        assertEquals(TaskView.OneList("Inbox"), OpenRequests.view("Inbox"))
        assertEquals(TaskView.Today, OpenRequests.view("@today"))
        assertEquals(TaskView.All, OpenRequests.view(""))
    }

    @Test fun `a plain start, or a tap on a notification, asks nothing`() {
        assertNull(OpenRequests.read(null))
        assertNull(OpenRequests.read(Intent()))
        assertNull("a task alone is the notification's; the shell leaves it", OpenRequests.read(intent(task = "a")))
    }

    @Test fun `a tap on a row asks for its list and carries the task along`() {
        assertEquals(OpenRequest(TaskView.OneList("Home"), null, "a"), OpenRequests.read(intent(list = "Home", task = "a")))
        assertEquals(OpenRequest(TaskView.All, null, null), OpenRequests.read(intent(list = "")))
        assertEquals(OpenRequest(null, "settings", null), OpenRequests.read(intent(screen = "settings")))
    }

    @Test fun `what was asked is taken out of the intent, so a rotation does not ask again, and the task stays`() {
        val tap = intent(list = "Home", task = "a")
        OpenRequests.accept(tap)
        assertEquals(OpenRequest(TaskView.OneList("Home"), null, "a"), OpenRequests.request.value)
        assertFalse(tap.hasExtra(Notices.EXTRA_LIST))
        assertEquals("for the detail panel, when it exists", "a", tap.getStringExtra(Notices.EXTRA_TASK))

        val asked = OpenRequests.request.value!!
        OpenRequests.done(asked)
        assertNull(OpenRequests.request.value)
        OpenRequests.accept(tap)
        assertNull("the same intent again asks nothing", OpenRequests.request.value)
    }

    @Test fun `a row of the widget also asks for its task, and a notification for its task alone`() {
        OpenRequests.accept(intent(list = "Home", task = "a"))
        assertEquals(TaskRequest("a"), OpenRequests.task.value)
        OpenRequests.opened(OpenRequests.task.value!!)
        OpenRequests.done(OpenRequests.request.value!!)

        OpenRequests.accept(intent(task = "b").putExtra(Notices.EXTRA_WHEN, true))
        assertNull(OpenRequests.request.value)
        assertEquals(TaskRequest("b", pickWhen = true), OpenRequests.task.value)
    }

    @Test fun `an intent replayed from the recent apps asks nothing`() {
        OpenRequests.accept(intent(list = "Home", task = "a").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        assertNull(OpenRequests.request.value)
        assertNull(OpenRequests.task.value)
    }

    @Test fun `a second tap replaces the first, and finishing the first does not drop the second`() {
        OpenRequests.accept(intent(list = "Home"))
        val first = OpenRequests.request.value!!
        OpenRequests.accept(intent(list = "Work"))
        OpenRequests.done(first)
        assertEquals(TaskView.OneList("Work"), OpenRequests.request.value?.view)
    }

    @Test fun `the shell switches to the screen of the view and opens the named screen on top`() {
        val all = setOf(Dest.TODAY, Dest.TASKS, Dest.SETTINGS)
        val list = OpenRequests.route(OpenRequest(TaskView.OneList("Home")), all::contains)
        assertEquals(ShellNav.screen(TaskView.OneList("Home")), list.first)
        assertNull(list.second)
        assertEquals(ShellNav.screen(TaskView.Today), OpenRequests.route(OpenRequest(TaskView.Today), all::contains).first)
        assertEquals(null to Dest.SETTINGS, OpenRequests.route(OpenRequest(screen = Dest.SETTINGS), all::contains))
    }

    @Test fun `a screen whose feature is off is not opened, and Today falls back to all tasks`() {
        val without = setOf(Dest.TASKS)
        assertEquals(ShellNav.screen(TaskView.All) to null, OpenRequests.route(OpenRequest(TaskView.Today, Dest.SETTINGS), without::contains))
        assertTrue(OpenRequests.route(OpenRequest(TaskView.OneList("Home")), emptySet<String>()::contains).first == null)
    }
}
