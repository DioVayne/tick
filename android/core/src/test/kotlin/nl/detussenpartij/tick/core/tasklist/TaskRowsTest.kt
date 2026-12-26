package nl.detussenpartij.tick.core.tasklist

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** The rows of the task screens: order, blocks and what stands on a row (as public/render.js draws them). */
class TaskRowsTest {
    // Wednesday 9 January 2030, 12:00 in Amsterdam (11:00 UTC).
    private val now = Instant.parse("2030-01-09T11:00:00Z").toEpochMilli()
    private val zone = ZoneId.of("Europe/Amsterdam")
    private fun context(language: String = "en", names: List<String> = listOf("Inbox", "Home", "Work"), me: String? = "u1") =
        RowContext(TaskTimes(zone, language), now, names, me)

    private fun t(id: String, vararg more: Pair<String, JsonElement>): Task = task(id, *more).asTask()
    private fun at(iso: String) = "remind_at" to str(iso)
    private val daily = "repeat" to buildJsonObject { put("rule", "FREQ=DAILY"); put("start", "2030-01-01T08:00:00.000Z"); put("at", "2030-01-09T08:00:00.000Z") }
    private fun list(view: TaskView, open: List<Task>, done: List<Task> = emptyList(), ticks: Map<String, Tick> = emptyMap(), c: RowContext = context()) =
        TaskRows.list(view, open, done, ticks, c)

    private fun tick(task: Task, at: Long = now) = task.id to Tick(task, emptyList(), at, Ticks.kindOf(task))

    @Test fun `pinned tasks come first, then the order of the list`() {
        val rows = list(TaskView.All, listOf(t("c", "position" to num(3)), t("a", "position" to num(1)), t("p", "position" to num(9), "pinned" to bool(true)), t("b", "position" to num(2)))).rows
        assertEquals(listOf("p", "a", "b", "c"), rows.map { it.id })
        assertEquals(listOf(true, false, false, false), rows.map { it.pinned })
    }

    @Test fun `subtasks stand under their parent in their own order, in one card`() {
        val rows = list(
            TaskView.All,
            listOf(
                t("a", "position" to num(1)), t("b", "position" to num(2)),
                t("k2", "parent_id" to str("a"), "position" to num(2)), t("k1", "parent_id" to str("a"), "position" to num(1), "pinned" to bool(true)),
            ),
        ).rows
        assertEquals(listOf("a", "k1", "k2", "b"), rows.map { it.id })
        assertEquals(listOf(false, true, true, false), rows.map { it.sub })
        assertEquals(listOf(Edge.First, Edge.Middle, Edge.Last, Edge.Only), rows.map { it.edge })
        assertFalse("a pin only counts for a top-level task", rows[1].pinned)
    }

    @Test fun `one list shows its own tasks, and a subtask whose parent is elsewhere stands on its own`() {
        val open = listOf(t("h", "list" to str("Home")), t("w", "list" to str("Work")), t("k", "parent_id" to str("w"), "list" to str("Home")))
        val rows = list(TaskView.OneList("Home"), open).rows
        assertEquals(setOf("h", "k"), rows.map { it.id }.toSet())
        assertTrue(rows.all { !it.sub && it.edge == Edge.Only })
        assertTrue("no pill in the list itself", rows.all { it.list == null })
    }

    @Test fun `the pill names the list in the colour of the list, grey for Inbox`() {
        val rows = list(TaskView.All, listOf(t("h", "list" to str("Home"), "position" to num(1)), t("i", "position" to num(2)))).rows
        assertEquals(listOf("Home", "Inbox"), rows.map { it.list })
        assertEquals(ListColors.of("Home", listOf("Inbox", "Home", "Work")), rows[0].listColor)
        assertNull(rows[1].listColor)
    }

    @Test fun `the time is written as the web app does, per language`() {
        val open = listOf(t("a", at("2030-01-11T13:30:00.000Z")))
        assertEquals("Fri, 11 Jan, 14:30", list(TaskView.All, open).rows[0].time)
        assertEquals("vr 11 jan, 14:30", list(TaskView.All, open, c = context("nl")).rows[0].time)
    }

    @Test fun `a time that has passed is red, one from before today is overdue, and both have a star`() {
        val open = listOf(
            t("yesterday", at("2030-01-08T08:00:00.000Z"), "position" to num(1)),
            t("morning", at("2030-01-09T08:00:00.000Z"), "position" to num(2)),
            t("tonight", at("2030-01-09T19:00:00.000Z"), "position" to num(3)),
            t("tomorrow", at("2030-01-10T08:00:00.000Z"), "position" to num(4)),
            t("none", "position" to num(5)),
        )
        val rows = list(TaskView.All, open).rows.associateBy { it.id }
        assertEquals(listOf(true, true, false, false, false), listOf("yesterday", "morning", "tonight", "tomorrow", "none").map { rows.getValue(it).timePast })
        assertEquals(listOf(true, false, false, false, false), listOf("yesterday", "morning", "tonight", "tomorrow", "none").map { rows.getValue(it).late })
        assertEquals(listOf(true, true, true, false, false), listOf("yesterday", "morning", "tonight", "tomorrow", "none").map { rows.getValue(it).star })
        assertNull(rows.getValue("none").time)
    }

    @Test fun `a task that still waits for its place after its time is not overdue`() {
        val row = list(TaskView.All, listOf(t("w", at("2030-01-08T08:00:00.000Z"), "cond_wait" to bool(true)))).rows[0]
        assertFalse(row.timePast)
        assertFalse(row.late)
    }

    @Test fun `repeat and place marks, and no place once its alert was given`() {
        val place = "location" to buildJsonObject { put("name", "Station"); put("lat", 52.0); put("lng", 5.0); put("radius", 150); put("trigger", "enter") }
        val rows = list(
            TaskView.All,
            listOf(
                t("r", at("2030-01-09T08:00:00.000Z"), daily, "position" to num(1)),
                t("p", place, "position" to num(2)),
                t("gone", place, "location_notified" to bool(true), "position" to num(3)),
            ),
        ).rows
        assertEquals(listOf(true, false, false), rows.map { it.repeat })
        assertEquals(listOf(null, "Station", null), rows.map { it.place })
    }

    @Test fun `the counter of subtasks counts the open ones and the done ones the server or the phone knows of`() {
        val a = t("a", "sub_done" to num(1))
        val open = listOf(a, t("k1", "parent_id" to str("a")), t("k2", "parent_id" to str("a")))
        val row = list(TaskView.All, open).rows[0]
        assertEquals(1 to 3, row.subDone to row.subTotal)
        // Ticked offline: the server's number is still 0, but the done subtask is among the recently done.
        val offline = list(TaskView.All, listOf(t("b"), t("o", "parent_id" to str("b"))), done = listOf(t("d", "parent_id" to str("b"), "done" to bool(true)))).rows[0]
        assertEquals(1 to 2, offline.subDone to offline.subTotal)
        assertEquals(0, list(TaskView.All, listOf(t("solo"))).rows[0].subTotal)
    }

    @Test fun `a subtask ticked a moment ago sinks to the bottom of its parent, ticked, and counts as done`() {
        val k1 = t("k1", "parent_id" to str("a"), "position" to num(1))
        val open = listOf(t("a"), k1, t("k2", "parent_id" to str("a"), "position" to num(2)))
        val before = list(TaskView.All, open, ticks = mapOf(tick(k1)))
        assertEquals(listOf("a", "k2", "k1"), before.rows.map { it.id })
        assertEquals(listOf(false, false, true), before.rows.map { it.pending })
        assertEquals(1 to 2, before.rows[0].subDone to before.rows[0].subTotal)
        assertTrue(before.rows[2].checked)
        // The database has it done now: the row and the counter stay as they were.
        val done = listOf(t("k1", "parent_id" to str("a"), "done" to bool(true)))
        val after = list(TaskView.All, open - k1, done = done, ticks = mapOf(tick(k1)))
        assertEquals(listOf("a", "k2", "k1"), after.rows.map { it.id })
        assertEquals(1 to 2, after.rows[0].subDone to after.rows[0].subTotal)
    }

    @Test fun `a ticked task is in the tray of the lists it was in`() {
        val h = t("h", "list" to str("Home"))
        val ticks = mapOf(tick(h, at = now - 1_000))
        assertEquals(listOf(TrayItem("h", "h", now - 1_000, list = "Home", listColor = ListColors.of("Home", context().names))), list(TaskView.All, listOf(h), ticks = ticks).tray)
        assertEquals("one list says its name already", listOf(TrayItem("h", "h", now - 1_000)), list(TaskView.OneList("Home"), listOf(h), ticks = ticks).tray)
        assertTrue(list(TaskView.OneList("Work"), listOf(h), ticks = ticks).tray.isEmpty())
        assertTrue(list(TaskView.All, listOf(h), ticks = ticks).rows.isEmpty())
    }

    /** `snippet(plainText(t.description))` in public/render.js. */
    @Test fun `the first line of the notes stands in the row, without the marks, at most 60 characters`() {
        fun note(text: String) = list(TaskView.All, listOf(t("a", "description" to str(text)))).rows[0].note
        assertEquals(null, note(""))
        assertEquals(null, note("  \n "))
        assertEquals("Passports", note("**Passports**\nand the tickets"))
        assertEquals("Milk", note("- [ ] Milk\n- [x] Bread"))
        assertEquals("a \"quoted\" word", note("a \"quoted\" word"))
        assertEquals("x".repeat(60), note("x".repeat(80)))
        assertEquals("no half character at the end", "x".repeat(59), note("x".repeat(59) + "\uD83D\uDE00"))
    }

    @Test fun `a row says when it was ticked and how long Undo stays`() {
        val k = t("k", "parent_id" to str("a"))
        val row = list(TaskView.All, listOf(t("a"), k), ticks = mapOf("k" to Tick(k, emptyList(), now - 1_000, Ticks.kindOf(k), stays = 9_000))).rows.first { it.pending }
        assertEquals(now - 1_000 to 9_000L, row.tickedAt to row.undoStays)
    }

    @Test fun `a task on someone else's name cannot be ticked here`() {
        val mine = t("mine", "claimed_by" to buildJsonObject { put("id", "u1"); put("name", "Sam") }, "position" to num(1))
        val theirs = t("theirs", "claimed_by" to buildJsonObject { put("id", "u2"); put("name", "Alex") }, "position" to num(2))
        assertEquals(listOf(false, true, false), list(TaskView.All, listOf(mine, theirs, t("free", "position" to num(3)))).rows.map { it.locked })
    }

    @Test fun `Today has overdue and today, the earliest first, with only the time for today`() {
        val open = listOf(
            t("evening", at("2030-01-09T19:00:00.000Z"), "list" to str("Home")),
            t("old", at("2030-01-07T08:00:00.000Z")),
            t("morning", at("2030-01-09T08:00:00.000Z")),
            t("older", at("2030-01-02T08:00:00.000Z")),
            t("tomorrow", at("2030-01-10T08:00:00.000Z")),
            t("none"),
            t("kid", "parent_id" to str("morning")),
        )
        val m = TaskRows.today(open, emptyList(), emptyMap(), context())
        assertEquals("Wednesday 9 January", m.day)
        assertEquals(listOf("older", "old"), m.late.map { it.id })
        assertEquals(listOf("morning", "kid", "evening"), m.today.map { it.id })
        assertEquals(2 to 2, m.lateCount to m.todayCount)
        assertEquals("Mon, 7 Jan, 09:00", m.late[1].time)
        assertEquals("09:00", m.today[0].time)
        assertTrue("in Today the heading says overdue, not the row", m.late.none { it.late })
        assertTrue(m.late.all { it.timePast })
        assertTrue("no stars in Today itself", (m.late + m.today).none { it.star })
        assertEquals("Home", m.today.last().list)
        assertEquals("Woensdag 9 januari", TaskRows.today(open, emptyList(), emptyMap(), context("nl")).day)
    }

    @Test fun `a repeating task ticked in Today stays there with Undo, on its next time`() {
        val before = t("r", at("2030-01-09T08:00:00.000Z"), daily)
        val moved = t("r", at("2030-01-10T08:00:00.000Z"), daily)
        val m = TaskRows.today(listOf(moved), emptyList(), mapOf(tick(before)), context())
        assertEquals(listOf("r"), m.today.map { it.id })
        assertTrue(m.today[0].pending && m.today[0].checked)
        assertEquals("as the web app: in Today only the time, also of the next day", "09:00", m.today[0].time)
        assertTrue(m.tray.isEmpty())
    }

    @Test fun `the numbers on the bar count what is due and what is open`() {
        val open = listOf(
            t("old", at("2030-01-07T08:00:00.000Z")), t("today", at("2030-01-09T19:00:00.000Z")), t("later", at("2030-01-12T08:00:00.000Z")),
            t("none"), t("kid", "parent_id" to str("none"), at("2030-01-09T08:00:00.000Z")),
        )
        assertEquals(Counts(due = 2, late = 1, open = 5), TaskRows.counts(open, context()))
        assertEquals(Counts(), TaskRows.counts(emptyList(), context()))
    }

    @Test fun `what was done keeps its order, with done subtasks under a done parent`() {
        val done = listOf(
            t("b", "done" to bool(true), "done_at" to str("2030-01-09T10:00:00.000Z"), at("2030-01-08T08:00:00.000Z")),
            t("k", "done" to bool(true), "parent_id" to str("a")),
            t("a", "done" to bool(true), "list" to str("Home")),
            // Its parent is still open, so it stands on its own; it has no list of its own to name.
            t("lone", "done" to bool(true), "parent_id" to str("open-parent")),
        )
        val rows = TaskRows.done(done, context())
        assertEquals(listOf("b", "a", "k", "lone"), rows.map { it.id })
        assertTrue(rows.all { it.checked && !it.pending })
        assertNull("a done task shows no time", rows[0].time)
        assertEquals(listOf("Inbox", "Home", null, null), rows.map { it.list })
    }
}
