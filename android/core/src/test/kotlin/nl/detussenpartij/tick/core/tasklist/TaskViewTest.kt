package nl.detussenpartij.tick.core.tasklist

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class TaskViewTest {
    @Test fun `a view is the same after going through the back stack as text`() {
        for (view in listOf(TaskView.Today, TaskView.All, TaskView.Done, TaskView.Inbox, TaskView.OneList("Home"), TaskView.OneList("a:b list:c"))) {
            assertEquals(view, TaskView.parse(view.arg))
        }
    }

    @Test fun `anything unknown is all tasks`() {
        assertEquals(TaskView.All, TaskView.parse(null))
        assertEquals(TaskView.All, TaskView.parse(""))
        assertEquals(TaskView.All, TaskView.parse("list:"))
        assertEquals(TaskView.All, TaskView.parse("something"))
    }

    @Test fun `a new task goes to the list on the screen, otherwise to Inbox`() {
        assertEquals("Home", TaskView.OneList("Home").addList)
        assertEquals("Inbox", TaskView.All.addList)
        assertEquals("Inbox", TaskView.Today.addList)
        assertEquals("Inbox", TaskView.Done.addList)
    }

    @Test fun `dates and times are written as the web app writes them`() {
        val at = Instant.parse("2030-12-04T13:05:00Z")
        val nl = TaskTimes(ZoneId.of("Europe/Amsterdam"), "nl")
        val en = TaskTimes(ZoneId.of("Europe/Amsterdam"), "en")
        assertEquals("wo 4 dec, 14:05", nl.full(at))
        assertEquals("Wed, 4 Dec, 14:05", en.full(at))
        assertEquals("14:05", nl.time(at))
        assertEquals("Woensdag 4 december", nl.day(at))
        assertEquals("Wednesday 4 December", en.day(at))
        assertEquals("another language reads English dates", "Wed, 4 Dec, 14:05", TaskTimes(ZoneId.of("Europe/Amsterdam"), "de").full(at))
        assertEquals("08:05", TaskTimes(ZoneId.of("America/New_York"), "en").time(at))
        assertEquals(nl, TaskTimes(ZoneId.of("Europe/Amsterdam"), "nl"))
    }
}
