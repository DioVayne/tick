package nl.detussenpartij.tick.core.notify

import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.logic.ReminderTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The buttons of a notification: the same outcomes as `notificationclick` in `public/sw.js` (`test/sw-click.test.ts`). */
class NoticeButtonsTest {
    private val backend = FakeBackend()
    private val board = FakeBoard()
    private val buttons = NoticeButtons(backend, board) { kind, status -> "app says $kind $status" }
    private val at = Instant.parse("2030-01-07T09:00:00Z")

    private fun reminder(id: String = "t1") = Notice(
        tag = id, title = "Call Sam", body = "About the trip", taskId = id, remindAt = "2030-01-07T09:00:00.000Z", check = true,
        actions = listOf(NoticeAction(Notice.DONE, "Done"), NoticeAction(Notice.SNOOZE, "In 1 hour")),
    )

    private fun press(notice: Notice, kind: String) = runBlocking {
        board.show(notice)
        val there = board.shown.last()
        board.shown.clear()
        buttons.press(there, kind)
    }

    @Test fun `Done ticks the task on the phone and takes the notification away`() {
        backend.tasks["t1"] = ReminderTask("t1", at)
        press(reminder(), Notice.DONE)
        assertEquals(listOf("done t1"), backend.log)
        assertTrue(board.on.isEmpty())
    }

    @Test fun `Done of a repeating task says which time it ticks`() {
        backend.tasks["t1"] = ReminderTask("t1", at)
        press(reminder().copy(occurrence = "2030-01-07T09:00:00.000Z"), Notice.DONE)
        assertEquals(listOf("done t1 2030-01-07T09:00:00.000Z"), backend.log)
    }

    @Test fun `In 1 hour of a repeating task says which time it moves`() {
        backend.tasks["t1"] = ReminderTask("t1", at)
        press(reminder().copy(occurrence = "2030-01-07T09:00:00.000Z"), Notice.SNOOZE)
        assertEquals(listOf("snooze t1 60 2030-01-07T09:00:00.000Z"), backend.log)
    }

    @Test fun `In 1 hour moves the reminder an hour on`() {
        backend.tasks["t1"] = ReminderTask("t1", at)
        press(reminder(), Notice.SNOOZE)
        assertEquals(listOf("snooze t1 60"), backend.log)
        assertTrue(board.on.isEmpty())
    }

    @Test fun `a task the phone has not seen yet is fetched first`() {
        backend.onServer = mapOf("t1" to ReminderTask("t1", at))
        press(reminder(), Notice.DONE)
        assertEquals(listOf("refresh", "done t1"), backend.log)
    }

    @Test fun `without a connection a button of an unknown task says so and stays`() {
        backend.onServer = null
        press(reminder(), Notice.DONE)
        assertEquals(listOf("refresh"), backend.log)
        val again = board.on.getValue("t1").notice
        assertEquals("app says offline 0", again.body)
        assertEquals(2, again.actions.size)
        assertTrue("it does not ring again", again.silent)
    }

    @Test fun `a task that is gone or already ticked is left alone`() {
        press(reminder(), Notice.DONE) // fetched, still unknown
        backend.tasks["t2"] = ReminderTask("t2", at, done = true)
        press(reminder("t2"), Notice.SNOOZE)
        backend.tasks["t3"] = ReminderTask("t3", at, deleted = true)
        press(reminder("t3"), Notice.DONE)
        assertEquals(listOf("refresh"), backend.log)
        assertTrue(board.on.isEmpty())
    }

    private val overdue = Notice(
        tag = "overdue-t1", title = "Overdue: Call Sam", taskId = "t1", check = true,
        actions = listOf(NoticeAction(Notice.DONE, "Done"), NoticeAction(Notice.TOMORROW, "Tomorrow")),
        failed = mapOf("offline" to "no connection", "auth" to "not logged in", "server" to "server error {status}"),
    )

    @Test fun `Tomorrow is the server's to do`() {
        press(overdue, Notice.TOMORROW)
        assertEquals(listOf("POST /api/tasks/t1/tomorrow", "refresh"), backend.log)
        assertTrue(board.on.isEmpty())
    }

    @Test fun `a server button that fails puts the notification back with the reason, in the server's words`() {
        backend.answer = { FakeBackend.OFFLINE }
        press(overdue, Notice.TOMORROW)
        assertEquals("no connection", board.on.getValue("t1").notice.body)
        assertEquals(2, board.on.getValue("t1").notice.actions.size)

        backend.answer = { FakeBackend.failed(503) }
        press(overdue, Notice.TOMORROW)
        assertEquals("server error 503", board.on.getValue("t1").notice.body)

        // Not logged in: trying again cannot work, so no buttons; a tap opens Tick.
        backend.answer = { FakeBackend.UNAUTHORIZED }
        press(overdue, Notice.TOMORROW)
        assertEquals("not logged in", board.on.getValue("t1").notice.body)
        assertEquals(emptyList<NoticeAction>(), board.on.getValue("t1").notice.actions)

        // The task is gone (404): nothing to try again.
        backend.answer = { FakeBackend.refused(404) }
        press(overdue, Notice.TOMORROW)
        assertTrue(board.on.isEmpty())
    }

    @Test fun `a late answer leaves the notification alone that came meanwhile`() {
        val answers = listOf<ApiResult>(ApiResult.Ok(200, """{"remind_at":"2030-01-08T13:30:00.000Z"}"""), FakeBackend.OFFLINE, FakeBackend.UNAUTHORIZED, FakeBackend.failed(503), FakeBackend.refused(404), FakeBackend.refused(409))
        for ((notice, kind) in listOf(overdue to Notice.TOMORROW, clash to Notice.FREE)) for (answer in answers) {
            backend.answer = {
                board.show(reminder().copy(tag = "hatrigger-t1", body = "Alex is home"))
                answer
            }
            press(notice, kind)
            assertEquals("$kind, $answer", "Alex is home", board.on.values.single().notice.body)
            assertEquals("nothing came after it", "Alex is home", board.shown.last().body)
        }
    }

    @Test fun `without the server's words the app uses its own`() {
        backend.answer = { FakeBackend.failed(500) }
        press(overdue.copy(failed = emptyMap()), Notice.TOMORROW)
        assertEquals("app says server 500", board.on.getValue("t1").notice.body)
    }

    @Test fun `accepting and declining an invitation`() {
        press(Notice(tag = "share-s1", title = "Sam shares a task", shareId = "s1"), Notice.ACCEPT)
        press(Notice(tag = "share-s2", title = "Sam shares a task", shareId = "s2"), Notice.DECLINE)
        press(Notice(tag = "slist-l1", title = "Sam shares a list", listInviteId = "l1"), Notice.ACCEPT)
        press(Notice(tag = "slist-l2", title = "Sam shares a list", listInviteId = "l2"), Notice.DECLINE)
        assertEquals(
            listOf("POST /api/shares/s1/accept", "POST /api/shares/s2/decline", "POST /api/shared-lists/l1/accept", "POST /api/shared-lists/l2/decline"),
            backend.log.filter { it != "refresh" },
        )
        assertTrue(board.on.isEmpty())
    }

    private val clash = Notice(
        tag = "clash-t1", title = "Call Sam clashes with Dentist", taskId = "t1", url = "/?task=t1&when=1",
        actions = listOf(NoticeAction(Notice.RESCHEDULE, "Reschedule"), NoticeAction(Notice.FREE, "To free moment")),
        moved = Moved("Moved to {when}", "en", "Europe/Amsterdam"),
    )

    @Test fun `To free moment shows the new time quietly`() {
        backend.answer = { ApiResult.Ok(200, """{"id":"t1","remind_at":"2030-01-08T13:30:00.000Z"}""") }
        press(clash, Notice.FREE)
        assertEquals(listOf("POST /api/tasks/t1/free", "refresh"), backend.log)
        val note = board.on.getValue("t1").notice
        assertEquals("Moved to Tue, 8 Jan, 14:30", note.body)
        assertEquals("Call Sam clashes with Dentist", note.title)
        assertTrue(note.silent)
        assertEquals(emptyList<NoticeAction>(), note.actions)
        assertEquals("t1", note.openTask)
    }

    @Test fun `the new time is written in the language the server gave`() {
        val at = Instant.parse("2030-01-08T13:30:00Z")
        assertEquals("di 8 jan, 14:30", NoticeButtons.whenText(at, Moved("x", "nl", "Europe/Amsterdam")).replace(".", ""))
        assertEquals("Tue, 8 Jan, 13:30", NoticeButtons.whenText(at, Moved("x", "en", "UTC")))
    }

    @Test fun `no free moment leaves a notification that opens the time picker`() {
        backend.answer = { FakeBackend.refused(409) }
        press(clash, Notice.FREE)
        val note = board.on.getValue("t1").notice
        assertEquals(emptyList<NoticeAction>(), note.actions)
        assertTrue(note.openWhen)
        assertEquals("t1", note.openTask)
    }

    @Test fun `a button that does not fit the notification only closes it`() {
        press(Notice(tag = "tick", title = "Test"), Notice.DONE)
        press(Notice(tag = "t1", title = "x", taskId = "t1"), "teleport")
        assertEquals(emptyList<String>(), backend.log)
        assertTrue(board.on.isEmpty())
        assertFalse(board.shown.any())
        assertNull(board.on["tick"])
    }
}
