package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class ReminderPlanTest {
    private val now: Instant = Instant.parse("2030-03-04T10:00:00Z")
    private fun at(minutes: Long): Instant = now.plus(Duration.ofMinutes(minutes))
    private fun task(id: String, minutes: Long?, done: Boolean = false, deleted: Boolean = false, notified: Boolean = false, gated: Boolean = false) =
        ReminderTask(id, minutes?.let(::at), done, deleted, notified, gated)

    private fun plan(vararg tasks: ReminderTask, shown: Set<String> = emptySet()) = ReminderPlan.plan(tasks.toList(), now, shown)

    @Test fun `a reminder whose time has come is due, a later one sets the alarm`() {
        val p = plan(task("a", -1), task("b", 0), task("c", 30), task("d", 90))
        assertEquals(listOf("a", "b"), p.due.map { it.id })
        assertEquals(at(30), p.next)
    }

    @Test fun `nothing with a reminder means no alarm at all`() {
        val p = plan(task("a", null), task("b", 10, done = true), task("c", 10, deleted = true), task("d", 10, gated = true))
        assertEquals(emptyList<ReminderTask>(), p.due)
        assertNull(p.next)
        assertNull(ReminderPlan.plan(emptyList(), now, emptySet()).next)
    }

    @Test fun `done, deleted and waiting tasks never ring`() {
        val p = plan(task("done", -5, done = true), task("trash", -5, deleted = true), task("gate", -5, gated = true), task("open", -5))
        assertEquals(listOf("open"), p.due.map { it.id })
    }

    @Test fun `what was shown is not shown again, also not after it was swiped away`() {
        val shown = setOf(ReminderPlan.key("a", at(-5)))
        assertEquals(emptyList<String>(), plan(task("a", -5), shown = shown).due.map { it.id })
        // The same task at a new time (snoozed, the next round of a repeat) is a new reminder.
        assertEquals(listOf("a"), plan(task("a", -1), shown = shown).due.map { it.id })
    }

    @Test fun `a reminder that was shown early by a push does not set an alarm`() {
        val shown = setOf(ReminderPlan.key("a", at(10)))
        val p = plan(task("a", 10), task("b", 20), shown = shown)
        assertEquals(at(20), p.next)
    }

    @Test fun `the server sent it already - still shown here for an hour, not after`() {
        assertEquals(listOf("a"), plan(task("a", -59, notified = true)).due.map { it.id })
        assertEquals(listOf("a"), plan(task("a", -60, notified = true)).due.map { it.id })
        assertEquals(emptyList<String>(), plan(task("a", -61, notified = true)).due.map { it.id })
        // A fresh login a week later does not ring for everything that passed.
        assertEquals(emptyList<String>(), plan(task("old", -60L * 24 * 7, notified = true), task("older", -60L * 24 * 30, notified = true)).due.map { it.id })
    }

    @Test fun `what came while this phone was reminding is shown up to a day late`() {
        fun due(minutes: Long, since: Long) = ReminderPlan.isDue(task("a", minutes, notified = true), now, emptySet(), at(since))
        assertTrue(due(-61, since = -61))
        assertTrue(due(-24 * 60, since = -3000))
        assertFalse(due(-24 * 60 - 1, since = -3000))
        // Passed before this phone began to remind: only within the hour.
        assertFalse(due(-61, since = -60))
        assertTrue(due(-59, since = -10))
        // A clock that was ahead then: no more than the hour.
        assertFalse(due(-61, since = 600))
        assertFalse("shown before", ReminderPlan.isDue(task("a", -120, notified = true), now, setOf(ReminderPlan.key("a", at(-120))), at(-3000)))
    }

    @Test fun `the server did not send it yet - shown however late, as the server would`() {
        assertEquals(listOf("a"), plan(task("a", -60L * 24 * 3)).due.map { it.id })
    }

    @Test fun `due reminders come earliest first, the same moment by id`() {
        val p = plan(task("z", -1), task("b", -30), task("a", -30), task("m", -10))
        assertEquals(listOf("a", "b", "m", "z"), p.due.map { it.id })
    }

    @Test fun `the alarm is for the earliest future reminder, whatever notified says`() {
        // A stale "notified" on a future time (the reminder was moved on this phone) must not hide the alarm.
        val p = plan(task("a", 45, notified = true), task("b", 50))
        assertEquals(at(45), p.next)
    }

    @Test fun `the key is the task and the exact time`() {
        assertEquals("a|${at(0).toEpochMilli()}", ReminderPlan.key("a", at(0)))
        assertFalse(ReminderPlan.key("a", at(0)) == ReminderPlan.key("a", at(1)))
        assertFalse(ReminderPlan.key("a", at(0)) == ReminderPlan.key("b", at(0)))
    }

    @Test fun `pruning keeps what a task still stands on and what is recent`() {
        val week = 60L * 24 * 7
        val shown = mapOf(
            ReminderPlan.key("still", at(-week * 4)) to at(-week * 4).toEpochMilli(), // old, but the task is still on this time
            ReminderPlan.key("moved", at(-week * 4)) to at(-week * 4).toEpochMilli(), // old and the task moved on
            ReminderPlan.key("recent", at(-60)) to at(-60).toEpochMilli(),            // the task is gone, but it is recent
            ReminderPlan.key("gone", at(-week - 1)) to at(-week - 1).toEpochMilli(),
        )
        val tasks = listOf(task("still", -week * 4, notified = true), task("moved", 10))
        val kept = ReminderPlan.prune(shown, tasks, now)
        assertEquals(setOf(ReminderPlan.key("still", at(-week * 4)), ReminderPlan.key("recent", at(-60))), kept.keys)
    }

    @Test fun `pruning never keeps more than the maximum, the newest stay`() {
        val shown = (0 until ReminderPlan.MAX_SHOWN + 50).associate { i -> ReminderPlan.key("t$i", at(-i.toLong())) to at(-i.toLong()).toEpochMilli() }
        val kept = ReminderPlan.prune(shown, emptyList(), now)
        assertEquals(ReminderPlan.MAX_SHOWN, kept.size)
        assertTrue(ReminderPlan.key("t0", at(0)) in kept)
        assertFalse(ReminderPlan.key("t${ReminderPlan.MAX_SHOWN + 49}", at(-(ReminderPlan.MAX_SHOWN + 49).toLong())) in kept)
    }

    @Test fun `a done or deleted task that keeps its time loses its entry only when it is old`() {
        val key = ReminderPlan.key("a", at(-30))
        val kept = ReminderPlan.prune(mapOf(key to at(-30).toEpochMilli()), listOf(task("a", -30, done = true)), now)
        assertEquals(setOf(key), kept.keys) // undo within the week does not ring again
    }

    @Test fun `a notification of a repeating task is stale when the task is on a later time, not on an earlier one`() {
        fun on(minutes: Long) = task("a", 55).copy(turn = at(minutes))
        assertTrue(ReminderPlan.stale(null, on(60), synced = false, turn = at(-5)))
        assertFalse(ReminderPlan.stale(null, on(-5), synced = true, turn = at(-5)))
        assertFalse("the phone's copy is behind", ReminderPlan.stale(null, on(-65), synced = true, turn = at(-5)))
        assertFalse("it no longer repeats", ReminderPlan.stale(null, task("a", 55), synced = true, turn = at(-5)))
        assertFalse("not of one time", ReminderPlan.stale(null, on(60), synced = true))
    }

    @Test fun `a notification is stale when its task is done, deleted or moved`() {
        assertTrue(ReminderPlan.stale(at(-5), task("a", -5, done = true), synced = false))
        assertTrue(ReminderPlan.stale(at(-5), task("a", -5, deleted = true), synced = false))
        assertTrue(ReminderPlan.stale(at(-5), task("a", 55), synced = false))
        assertTrue(ReminderPlan.stale(at(-5), task("a", null), synced = false))
        assertFalse(ReminderPlan.stale(at(-5), task("a", -5), synced = true))
        // Marked as sent by the server is no reason to take it away.
        assertFalse(ReminderPlan.stale(at(-5), task("a", -5, notified = true), synced = true))
        // A notification without a time (a share that was ticked off) only goes when the task is no longer open.
        assertFalse(ReminderPlan.stale(null, task("a", 55), synced = true))
    }

    @Test fun `a task the phone does not know is only gone after a sync`() {
        assertFalse(ReminderPlan.stale(at(-5), null, synced = false))
        assertTrue(ReminderPlan.stale(at(-5), null, synced = true))
    }
}
