package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** The Kotlin side of [Badge]: the moment and the time zone are arguments. What counts is in BadgeGoldenTest. */
class BadgeTest {
    private data class Task(
        override val id: String,
        override val remindAt: Instant?,
        override val done: Boolean = false,
        override val isSubtask: Boolean = false,
        override val deleted: Boolean = false,
        override val condWait: Boolean = false,
    ) : TodayTask

    private val now = Instant.parse("2026-10-21T10:00:00Z")
    private val late = Task("laat", Instant.parse("2026-10-21T22:30:00Z"))
    private val overdue = Task("te laat", Instant.parse("2026-10-20T21:30:00Z"))

    @Test fun `the zone decides where today starts and ends`() {
        val ams = ZoneId.of("Europe/Amsterdam")
        // 22:30 UTC is 00:30 tomorrow in Amsterdam; 21:30 UTC yesterday was 23:30 there.
        assertEquals(DueCount(count = 1, overdue = 1), Badge.dueCount(listOf(late, overdue), now, ams))
        assertEquals(DueCount(count = 2, overdue = 1), Badge.dueCount(listOf(late, overdue), now, ZoneId.of("UTC")))
        // In Pago Pago it is still the 20th, 23:00: the first is for tomorrow there, the second for today.
        assertEquals(DueCount(count = 1, overdue = 0), Badge.dueCount(listOf(late, overdue), now, ZoneId.of("Pacific/Pago_Pago")))
        assertEquals(Instant.parse("2026-10-20T22:00:00Z"), Badge.dueTasks(listOf(late), now, ams).today)
    }

    @Test fun `the tasks come back as they were given, earliest first, and the list given is left alone`() {
        val given = listOf(late, overdue, Task("zonder", null), Task("af", now, done = true))
        val due = Badge.dueTasks(given, now, ZoneId.of("UTC"))
        assertEquals(listOf("te laat", "laat"), due.tasks.map { it.id })
        assertSame(overdue, due.tasks[0])
        assertEquals(listOf("laat", "te laat", "zonder", "af"), given.map { it.id })
    }
}
