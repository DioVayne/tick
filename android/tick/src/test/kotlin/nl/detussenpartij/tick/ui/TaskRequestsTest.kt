package nl.detussenpartij.tick.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the extras of a notification's intent ask the app to open. */
class TaskRequestsTest {
    @Test fun `a reminder opens its task, the button Another time also the picker`() {
        assertEquals(TaskRequest("t1"), OpenRequests.parse("t1", pickWhen = false, url = null, placeTask = null))
        assertEquals(TaskRequest("t1", pickWhen = true), OpenRequests.parse("t1", pickWhen = true, url = null, placeTask = null))
    }

    @Test fun `a push notification with the server's own target opens the task in it`() {
        assertEquals(TaskRequest("a b"), OpenRequests.parse(null, false, "/?task=a%20b&geo=1", null))
        assertEquals(TaskRequest("t2"), OpenRequests.parse(null, false, "https://tick.example.com/?geo=1&task=t2", null))
        assertNull("a shared task has its own screen in the web app; here the list", OpenRequests.parse(null, false, "/?share=s1", null))
        assertNull(OpenRequests.parse(null, false, "/", null))
        assertNull(OpenRequests.parse(null, false, "not a link at all %%", null))
    }

    @Test fun `a place alert opens its task`() {
        assertEquals(TaskRequest("t3"), OpenRequests.parse(null, false, null, "t3"))
        assertEquals("the reminder's own task wins", TaskRequest("t1"), OpenRequests.parse("t1", false, "/?task=t2", "t3"))
    }

    @Test fun `an intent without a task opens nothing, and the picker never opens without the reminder's task`() {
        assertNull(OpenRequests.parse(null, false, null, null))
        assertNull(OpenRequests.parse(" ", true, null, ""))
        assertEquals(TaskRequest("t3"), OpenRequests.parse(null, pickWhen = true, url = null, placeTask = "t3"))
    }
}
