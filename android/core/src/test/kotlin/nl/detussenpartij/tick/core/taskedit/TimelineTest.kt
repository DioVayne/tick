package nl.detussenpartij.tick.core.taskedit

import androidx.compose.runtime.Composable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The timeline of a task: which lines there are, in which order and with which sentences, against what `draw` in
 * public/composer.js and `drawRail` in public/detail.js make with `step()` of public/steps.js.
 */
class TimelineTest {
    private val words = TestWords.words
    private val formats = TestWords.formats
    private val friday: Instant = Instant.parse("2030-01-11T14:00:00Z")

    private fun composer(draft: ComposerDraft, guess: Guess? = null, list: String = Task.INBOX) = Timelines.composer(draft, guess, list, NOW, words, formats)
    private fun detail(task: Task, closed: Boolean = task.done || task.deleted) = Timelines.detail(task, NOW, words, formats, closed)
    private fun List<Step>.sentences() = map { it.sentence }
    private fun List<Step>.of(kind: String) = single { it.kind == kind }

    // ---------- a new task ----------

    @Test fun `a new task starts with Remind me, Repeat and its list, nothing chosen`() {
        val steps = composer(ComposerDraft(title = "Call Sam"))
        assertEquals(listOf(Step.WHEN, Step.REPEAT, Step.LIST), steps.map { it.kind })
        assertEquals(listOf("Remind me…", "Repeat", "In Inbox"), steps.sentences())
        assertTrue("nothing has the colour of its line", steps.none { it.on })
        assertTrue("nothing to clear", steps.all { it.actions.isEmpty() })
        assertTrue(steps.all { it.opens })
    }

    @Test fun `what is picked stands out and can be cleared`() {
        val steps = composer(ComposerDraft(title = "Call Sam", remind = friday, repeat = "FREQ=WEEKLY", list = "Work"))
        assertEquals(listOf("Remind me Fri, 11 Jan, 15:00", "[FREQ=WEEKLY]", "In Work"), steps.sentences())
        assertTrue(steps.all { it.on })
        assertEquals(listOf("Remove reminder", "Clear: Repeat", "Clear: List"), steps.map { it.actions.single().says })
        assertEquals(listOf("Clear", "Clear", "Clear"), steps.map { it.actions.single().label })
        assertTrue(steps.all { it.actions.single().id == StepAction.CLEAR })
    }

    @Test fun `a rhythm Tick has no words for is shown as its rule`() {
        assertEquals("X-ODD", composer(ComposerDraft(repeat = "X-ODD")).of(Step.REPEAT).sentence)
    }

    @Test fun `a time found in the title is a suggestion with Ignore`() {
        val guess = Guess(friday, "Call Sam", "friday 15:00", today = false)
        val step = composer(ComposerDraft(title = "Call Sam friday 15:00"), guess).of(Step.WHEN)
        assertEquals("Remind me Fri, 11 Jan, 15:00 · from your text", step.sentence)
        assertTrue(step.on)
        assertEquals(listOf(StepAction(StepAction.IGNORE, "Ignore")), step.actions)
        // The time Today gives says so.
        assertEquals("for today", composer(ComposerDraft(title = "Call Sam"), guess.copy(today = true)).of(Step.WHEN).note)
    }

    @Test fun `the list on the screen is not a choice, another one is`() {
        val onHome = composer(ComposerDraft(title = "x"), list = "Home").of(Step.LIST)
        assertEquals("In Home", onHome.sentence)
        assertFalse(onHome.on)
        assertTrue(onHome.actions.isEmpty())
        val moved = composer(ComposerDraft(title = "x", list = "Work"), list = "Home").of(Step.LIST)
        assertTrue(moved.on)
        assertEquals("Clear: List", moved.actions.single().says)
    }

    @Test fun `the notes and the subtasks are lines once more was asked for`() {
        assertEquals(3, composer(ComposerDraft(title = "x", description = "kept, but not shown yet")).size)
        val empty = composer(ComposerDraft(title = "x", more = true))
        assertEquals(listOf(Step.WHEN, Step.REPEAT, Step.LIST, Step.NOTES, Step.SUBTASKS), empty.map { it.kind })
        assertEquals(listOf("Description", "Subtasks"), empty.takeLast(2).sentences())
        val filled = composer(ComposerDraft(title = "x", more = true, description = "  Bring the forms\nand a pen ", subtasks = listOf("a", "b", "c")))
        assertEquals(listOf("Bring the forms", "3 subtasks"), filled.takeLast(2).sentences())
        assertEquals(listOf("Clear: Description", "Clear: Subtasks"), filled.takeLast(2).map { it.actions.single().says })
        assertEquals("1 subtask", composer(ComposerDraft(more = true, subtasks = listOf("a"))).of(Step.SUBTASKS).sentence)
    }

    // ---------- a task that exists ----------

    @Test fun `a plain task shows Remind me, Repeat and its list`() {
        val steps = detail(task("a", "list" to str("Home")).asTask())
        assertEquals(listOf(Step.WHEN, Step.REPEAT, Step.LIST), steps.map { it.kind })
        assertEquals(listOf("Remind me…", "Repeat", "In Home"), steps.sentences())
        assertTrue(steps.none { it.on } && steps.all { it.opens } && steps.all { it.actions.isEmpty() && it.pills.isEmpty() })
    }

    @Test fun `a task with a time to come can go to the calendar, and its time can be removed`() {
        val steps = detail(task("a", "remind_at" to str("2030-01-11T14:00:00.000Z")).asTask())
        assertEquals(listOf(Step.WHEN, Step.CALENDAR, Step.REPEAT, Step.LIST), steps.map { it.kind })
        assertEquals(listOf("Remind me Fri, 11 Jan, 15:00", "Add to calendar", "Repeat", "In Inbox"), steps.sentences())
        val time = steps.of(Step.WHEN)
        assertTrue(time.on)
        assertFalse(time.past)
        assertEquals(listOf(StepAction(StepAction.CLEAR, "Clear", "Remove reminder")), time.actions)
        assertTrue(time.pills.isEmpty())
    }

    @Test fun `a time that has gone by is red and offers an hour more`() {
        val late = detail(task("a", "remind_at" to str("2030-01-08T08:00:00.000Z")).asTask()).of(Step.WHEN)
        assertTrue(late.past)
        assertEquals(listOf(StepAction(StepAction.SNOOZE, "Remind me in 1 hour")), late.pills)
        // A task that also waits for its place is not late.
        val waiting = detail(task("a", "remind_at" to str("2030-01-08T08:00:00.000Z"), "cond_wait" to bool(true)).asTask()).of(Step.WHEN)
        assertFalse(waiting.past)
        assertTrue(waiting.pills.isEmpty())
    }

    @Test fun `a repeating task says its rhythm, counted from where it started`() {
        val weekly = buildJsonObject {
            put("rule", "FREQ=WEEKLY")
            put("start", "2030-01-02T08:00:00.000Z")
            put("at", "2030-01-16T08:00:00.000Z")
        }
        var startedAt: Instant? = null
        val seeing = TimelineFormats(formats.time) { rule, start -> "[$rule]".also { startedAt = start } }
        val step = Timelines.detail(task("a", "remind_at" to str("2030-01-16T08:00:00.000Z"), "repeat" to weekly).asTask(), NOW, words, seeing).of(Step.REPEAT)
        assertEquals("[FREQ=WEEKLY]", step.sentence)
        assertEquals(Instant.parse("2030-01-02T08:00:00Z"), startedAt)
        assertTrue(step.on)
        assertEquals("Clear: Repeat", step.actions.single().says)
    }

    @Test fun `a subtask does not repeat and is in the list of its parent`() {
        val steps = detail(task("k", "parent_id" to str("a"), "list" to str("Home")).asTask())
        assertEquals(listOf(Step.WHEN, Step.LIST), steps.map { it.kind })
        val list = steps.of(Step.LIST)
        assertEquals("In Home · Follows the parent task", list.sentence)
        assertFalse("the list of a subtask cannot be picked", list.opens)
    }

    @Test fun `a completed task only shows what it had`() {
        val bare = detail(task("a", "done" to bool(true)).asTask())
        assertEquals(listOf("In Inbox"), bare.sentences())
        assertFalse(bare.single().opens)
        val full = detail(task("a", "done" to bool(true), "remind_at" to str("2030-01-08T08:00:00.000Z")).asTask())
        assertEquals(listOf("Remind me Tue, 8 Jan, 09:00", "In Inbox"), full.sentences())
        assertTrue("nothing to tap, clear or snooze", full.all { !it.opens && it.actions.isEmpty() && it.pills.isEmpty() && !it.past })
        // Ticked a moment ago: the same, though the task itself is still open.
        assertEquals(listOf("In Inbox"), detail(task("a").asTask(), closed = true).sentences())
        assertEquals(listOf("In Inbox"), detail(task("a", "deleted_at" to str("2030-01-08T08:00:00.000Z")).asTask()).sentences())
        assertNull(bare.single().note)
    }

    // ---------- lines of features ----------

    private fun line(id: String, order: Int) = TimelineLine(id, order) { Nothing() }

    @Composable private fun Nothing() = Unit

    private fun List<TimelineEntry>.names() = map {
        when (it) {
            is TimelineEntry.Built -> it.step.kind
            is TimelineEntry.Added -> it.line.id
        }
    }

    @Test fun `the lines of features stand where steps js puts them`() {
        val lines = listOf(line("file", TimelineOrder.ATTACHMENT), line("share", TimelineOrder.SHARE), line("place", TimelineOrder.PLACE), line("ha", TimelineOrder.HOME_ASSISTANT))
        // composer.js: when, repeat, place, hatrigger, list, share; and behind "more": note, subs, file.
        val composer = Timelines.merge(composer(ComposerDraft(title = "x", more = true)), lines)
        assertEquals(listOf("when", "repeat", "place", "ha", "list", "share", "note", "subs", "file"), composer.names())
        // detail.js: when, addcal, repeat, place, hatrigger, list.
        val detail = Timelines.merge(detail(task("a", "remind_at" to str("2030-01-11T14:00:00.000Z")).asTask()), listOf(line("ha", TimelineOrder.HOME_ASSISTANT), line("place", TimelineOrder.PLACE)))
        assertEquals(listOf("when", "addcal", "repeat", "place", "ha", "list"), detail.names())
    }

    @Test fun `a line without a place of its own comes before the list, and lines at one place keep their order`() {
        val merged = Timelines.merge(composer(ComposerDraft(title = "x")), listOf(TimelineLine("b") { Nothing() }, TimelineLine("a") { Nothing() }, line("same-as-list", TimelineOrder.LIST)))
        assertEquals(listOf("when", "repeat", "b", "a", "list", "same-as-list"), merged.names())
    }

    @Test fun `the order of the lines is the one of the web app`() {
        val order = listOf(
            TimelineOrder.WHEN, TimelineOrder.CALENDAR, TimelineOrder.REPEAT, TimelineOrder.PLACE, TimelineOrder.HOME_ASSISTANT, TimelineOrder.FEATURE,
            TimelineOrder.LIST, TimelineOrder.WATCH, TimelineOrder.SHARE, TimelineOrder.COPIES, TimelineOrder.NOTES, TimelineOrder.SUBTASKS, TimelineOrder.ATTACHMENT,
        )
        assertEquals(order.sorted(), order)
        assertEquals(order.size, order.toSet().size)
    }
}
