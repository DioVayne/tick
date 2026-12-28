package nl.detussenpartij.tick.core.taskedit

import androidx.compose.runtime.saveable.SaverScope
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.data.DayPrefs
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.testing.ANYBODY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalTime

/**
 * The composer's own rules, as `guess`, `defaultList`, `isOpen`, `submit` and `reset` in public/composer.js: the time
 * found in the title and Ignore, the time a task gets on Today, the list of the screen, and what Save makes.
 */
class ComposerStateTest {
    private val prefs = DayPrefs()
    private val all = ComposerRules(TaskView.All)
    private val today = ComposerRules(TaskView.Today)

    private fun ComposerRules.guess(title: String, draft: ComposerDraft = ComposerDraft(title = title), now: Instant = NOW) = guess(draft, now, AMSTERDAM, prefs)
    private fun ComposerRules.save(draft: ComposerDraft, now: Instant = NOW) = newTask(draft, now, AMSTERDAM, prefs)

    // ---------- the list and the screen ----------

    @Test fun `a new task goes to the list on the screen, else to Inbox`() {
        assertEquals(Task.INBOX, all.defaultList)
        assertEquals(Task.INBOX, today.defaultList)
        assertEquals(Task.INBOX, ComposerRules(TaskView.Done).defaultList)
        assertEquals("Home", ComposerRules(TaskView.OneList("Home")).defaultList)
        assertTrue(today.today)
        assertFalse(all.today || ComposerRules(TaskView.OneList("Home")).today)
    }

    @Test fun `picking the list of the screen is picking none`() {
        val home = ComposerState(ComposerRules(TaskView.OneList("Home")))
        assertEquals("Home", home.list)
        home.pickList("Work")
        assertEquals("Work", home.draft.list)
        assertEquals("Work", home.list)
        home.pickList("Home")
        assertNull(home.draft.list)
        home.pickList("Work")
        home.pickList(null)
        assertEquals("Home", home.list)
        assertFalse(home.draft.filled)
    }

    // ---------- the time in the title ----------

    @Test fun `a time in the title is suggested and leaves the title, in Dutch and in English`() {
        val nl = all.guess("Tandarts bellen morgen 15:00")!!
        assertEquals(Instant.parse("2030-01-10T14:00:00Z"), nl.at)
        assertEquals("Tandarts bellen", nl.title)
        assertFalse(nl.today)
        val en = all.guess("Call the dentist tomorrow 15:00")!!
        assertEquals(Instant.parse("2030-01-10T14:00:00Z"), en.at)
        assertEquals("Call the dentist", en.title)
        // A day without a time gets the time of the setting.
        assertEquals(Instant.parse("2030-01-10T06:30:00Z"), all.guess(ComposerDraft(title = "Call Sam tomorrow"), NOW, AMSTERDAM, DayPrefs(defaultTime = LocalTime.of(7, 30)))!!.at)
    }

    @Test fun `no suggestion without a time, for a time that is all there is, or once a reminder is picked`() {
        assertNull(all.guess("Call the dentist"))
        assertNull(all.guess(""))
        assertNull("the words of the time are the whole title", all.guess("tomorrow 15:00"))
        assertNull(all.guess("Call Sam tomorrow 15:00", ComposerDraft(title = "Call Sam tomorrow 15:00", remind = NOW.plusSeconds(3600))))
    }

    @Test fun `Ignore dismisses these words, and other words are a new suggestion`() {
        val state = ComposerState(all)
        state.type("Read about tomorrow 15:00")
        val guess = all.guess(state.draft.title, state.draft)!!
        state.ignore(guess)
        assertEquals(guess.match, state.draft.ignored)
        assertNull(all.guess(state.draft.title, state.draft))
        // The title is typed on, the same words stay dismissed.
        state.type("Read a lot about tomorrow 15:00")
        assertNull(all.guess(state.draft.title, state.draft))
        // Another time is another suggestion.
        state.type("Read a lot about friday 15:00")
        assertEquals(Instant.parse("2030-01-11T14:00:00Z"), all.guess(state.draft.title, state.draft)!!.at)
    }

    // ---------- Today ----------

    @Test fun `on Today a task without a time gets the next whole hour`() {
        val guess = today.guess("Call Sam", now = Instant.parse("2030-01-09T13:20:00Z"))!!
        assertEquals(Instant.parse("2030-01-09T14:00:00Z"), guess.at)
        assertEquals("Call Sam", guess.title)
        assertTrue(guess.today)
        assertEquals(ComposerRules.TODAY, guess.match)
        // Never past midnight: from 23:00 it is 23:59.
        assertEquals(Instant.parse("2030-01-09T22:59:00Z"), today.guess("Call Sam", now = Instant.parse("2030-01-09T22:30:00Z"))!!.at)
        assertNull("nothing typed yet", today.guess("  "))
        assertNull("not on another screen", all.guess("Call Sam"))
    }

    @Test fun `on Today a time in the title wins, and Ignore gives a task without a time`() {
        val found = today.guess("Call Sam tomorrow 15:00")!!
        assertFalse(found.today)
        assertEquals(Instant.parse("2030-01-10T14:00:00Z"), found.at)
        val state = ComposerState(today)
        state.type("Call Sam")
        state.ignore(today.guess("Call Sam", state.draft)!!)
        assertNull(today.guess("Call Sam", state.draft))
        assertNull(state.save(NOW, AMSTERDAM, prefs)!!.remind)
    }

    // ---------- Save ----------

    @Test fun `Save makes a task of what was typed and picked`() {
        val task = all.save(
            ComposerDraft(
                title = "  Water the garden ", remind = Instant.parse("2030-01-11T14:00:00Z"), repeat = "FREQ=DAILY", list = "Home",
                description = " Front and back \n", subtasks = listOf("Hose", "Can"), fields = mapOf("location" to buildJsonObject { put("id", "p1") }, "gone" to JsonNull),
            ),
        )!!
        assertEquals("Water the garden", task.title)
        assertEquals(Instant.parse("2030-01-11T14:00:00Z"), task.remind)
        assertEquals("Home", task.list)
        assertEquals("""{"location":{"id":"p1"},"description":"Front and back","repeat":"FREQ=DAILY"}""", task.more.toString())
        assertEquals(listOf("Hose", "Can"), task.subtasks)
    }

    @Test fun `Save takes the suggested time and the title without its words`() {
        val task = all.save(ComposerDraft(title = "Call the dentist tomorrow 15:00 "))!!
        assertEquals("Call the dentist", task.title)
        assertEquals(Instant.parse("2030-01-10T14:00:00Z"), task.remind)
        assertEquals(Task.INBOX, task.list)
        assertEquals("""{"description":""}""", task.more.toString())
        // Dismissed: the words stay in the title, and there is no time.
        val guess = all.guess("Call the dentist tomorrow 15:00")!!
        val kept = all.save(ComposerDraft(title = "Call the dentist tomorrow 15:00", ignored = guess.match))!!
        assertEquals("Call the dentist tomorrow 15:00", kept.title)
        assertNull(kept.remind)
        // A picked reminder is the reminder, whatever the title says.
        val picked = all.save(ComposerDraft(title = "Call the dentist tomorrow 15:00", remind = Instant.parse("2030-02-01T08:00:00Z")))!!
        assertEquals("Call the dentist tomorrow 15:00", picked.title)
        assertEquals(Instant.parse("2030-02-01T08:00:00Z"), picked.remind)
    }

    @Test fun `without a title nothing is saved, and after Save the composer is empty`() {
        val state = ComposerState(ComposerRules(TaskView.OneList("Home")))
        state.remind(NOW)
        state.type("   ")
        assertNull(state.save(NOW, AMSTERDAM, prefs))
        assertNotNull("what was picked is still there", state.draft.remind)
        state.type("Call Sam")
        state.toggle(Editing.SUBTASKS)
        assertTrue(state.addSubtask(" Find the number "))
        assertFalse(state.addSubtask("   "))
        val task = state.save(NOW, AMSTERDAM, prefs)!!
        assertEquals("Home", task.list)
        assertEquals(listOf("Find the number"), task.subtasks)
        assertEquals(ComposerDraft(), state.draft)
    }

    // ---------- the draft ----------

    @Test fun `the composer shows its sentences once there is something`() {
        assertFalse(ComposerDraft().open)
        assertTrue(ComposerDraft(title = "a").open)
        assertTrue(ComposerDraft(remind = NOW).open)
        assertTrue(ComposerDraft(more = true).open)
        assertTrue(ComposerDraft(editing = Editing.NOTES).open)
        assertTrue(ComposerDraft(title = "  ").empty)
        assertFalse(ComposerDraft(title = " ", subtasks = listOf("a")).empty)
        assertFalse(ComposerDraft(title = "a").empty)
        assertFalse("a title alone is not something picked", ComposerDraft(title = "a").filled)
        assertTrue(ComposerDraft(fields = mapOf("location" to JsonPrimitive("x"))).filled)
    }

    @Test fun `typing keeps one line of at most 500 characters`() {
        val state = ComposerState(all)
        state.type("one\ntwo")
        assertEquals("one two", state.draft.title)
        state.type("x".repeat(600))
        assertEquals(500, state.draft.title.length)
    }

    @Test fun `notes hold what the server takes, and a whole document that is pasted does not come along`() {
        val state = ComposerState(all)
        state.type("Read this")
        state.describe("語".repeat(400_000))
        assertEquals(10_000, state.draft.description.length)
        assertEquals(10_000, state.save(NOW, AMSTERDAM, prefs)!!.more.text("description")!!.length)
        // An emoji on the border goes in whole or not at all.
        state.describe("x".repeat(9_999) + "\uD83D\uDE00")
        assertEquals("x".repeat(9_999), state.draft.description)
    }

    @Test fun `the boxes for the notes and the subtasks open one at a time`() {
        val state = ComposerState(all)
        state.toggle(Editing.NOTES)
        assertEquals(Editing.NOTES, state.draft.editing)
        assertTrue(state.draft.more)
        state.toggle(Editing.SUBTASKS)
        assertEquals(Editing.SUBTASKS, state.draft.editing)
        state.toggle(Editing.SUBTASKS)
        assertNull(state.draft.editing)
        state.describe("Notes")
        state.addSubtask("a")
        state.addSubtask("b")
        state.removeSubtask(0)
        assertEquals(listOf("b"), state.draft.subtasks)
        state.toggle(Editing.NOTES)
        state.clearNotes()
        assertEquals("", state.draft.description)
        assertNull(state.draft.editing)
        state.clearSubtasks()
        assertEquals(emptyList<String>(), state.draft.subtasks)
    }

    @Test fun `a line of a feature sets and takes away a field`() {
        val state = ComposerState(all)
        state.put("location", JsonPrimitive("p1"))
        assertTrue(state.draft.filled)
        state.put("location", null)
        assertFalse(state.draft.filled)
        state.put("location", JsonPrimitive("p1"))
        state.put("location", JsonNull)
        assertEquals(emptyMap<String, Any>(), state.draft.fields)
    }

    private val full = ComposerDraft(
        title = "Call Sam", remind = Instant.parse("2030-01-11T14:00:00Z"), repeat = "FREQ=DAILY", list = "Work", description = "a\nb",
        subtasks = listOf("one", "two"), fields = mapOf("location" to buildJsonObject { put("id", "p1") }), more = true, editing = Editing.SUBTASKS, ignored = "morgen",
    )

    @Test fun `a draft survives a rotation and the system stopping the app`() {
        assertEquals(full, ComposerDraft.fromJson(full.toJson()))
        assertEquals(ComposerDraft(), ComposerDraft.fromJson(ComposerDraft().toJson()))
        assertNull(ComposerDraft.fromJson(null))
        assertNull(ComposerDraft.fromJson("not json {"))
        val saver = ComposerState.saver(today)
        val saved = with(saver) { SaverScope { true }.save(ComposerState(today, full)) }!!
        val back = saver.restore(saved)!!
        assertEquals(full, back.draft)
        assertTrue(back.rules.today)
    }

    @Test fun `there is one draft for every composer until it is empty, and an empty one is not kept`() {
        ComposerDrafts.clear()
        assertNull(ComposerDrafts.of(ANYBODY))
        ComposerDrafts.keep(ANYBODY, full)
        assertTrue(ComposerDrafts.waits)
        assertEquals("the box that was open is closed", full.copy(editing = null), ComposerDrafts.of(ANYBODY))
        assertEquals("it stays", full.copy(editing = null), ComposerDrafts.of(ANYBODY))
        assertNull("nobody is logged in", ComposerDrafts.of(null))
        ComposerDrafts.keep(ANYBODY, ComposerDraft(title = "  ", more = true))
        assertNull(ComposerDrafts.of(ANYBODY))
        assertFalse(ComposerDrafts.waits)
        ComposerDrafts.keep(ANYBODY, full)
        ComposerDrafts.clear()
        assertNull(ComposerDrafts.of(ANYBODY))
    }

    @Test fun `a composer that comes back has what another one made of the draft`() {
        ComposerDrafts.clear()
        val state = ComposerState(all, full)
        ComposerDrafts.keep(ANYBODY, full)
        ComposerDrafts.open(state, ANYBODY)
        assertEquals("nothing changed: also the box is open still", full, state.draft)
        ComposerDrafts.keep(ANYBODY, full.copy(title = "Something else"))
        ComposerDrafts.open(state, ANYBODY)
        assertEquals("Something else", state.draft.title)
        assertFalse(state.emptied)
        ComposerDrafts.keep(ANYBODY, ComposerDraft())
        ComposerDrafts.open(state, ANYBODY)
        assertTrue("saved there: nothing is made twice", state.draft.empty && state.emptied)
        // Without a login nothing is kept, so nothing says that it is gone.
        val alone = ComposerState(all, full)
        ComposerDrafts.open(alone, null)
        assertEquals(full, alone.draft)
    }
}
