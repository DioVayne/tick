package nl.detussenpartij.tick.feature

import android.content.Intent
import android.provider.CalendarContract
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.feature.detail.DetailCalendar
import nl.detussenpartij.tick.feature.detail.DetailData
import nl.detussenpartij.tick.feature.detail.Loaded
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** What the detail panel decides itself: which task and subtasks it shows, what its status line says, and the appointment "Add to calendar" makes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DetailLogicTest {
    private fun SampleTick.detail(id: String): Loaded = runBlocking { DetailData.of(repo, id).first() }
    private fun SampleTick.here(id: String) = (detail(id) as Loaded.Here).model

    private fun task(vararg more: Pair<String, Any?>): Task = Task.fromJson(
        buildJsonObject {
            put("id", "a")
            put("title", "Call Sam")
            put("list", "Inbox")
            put("position", 0)
            put("done", false)
            for ((k, v) in more) {
                when (v) {
                    null -> put(k, JsonNull)
                    is String -> put(k, v)
                    is Number -> put(k, v)
                    is Boolean -> put(k, v)
                    is JsonObject -> put(k, v)
                    else -> error("no json for $v")
                }
            }
        },
    )!!

    // ---------- the task and what belongs to it ----------

    @Test fun `a task comes with its subtasks in their order, open and completed`() {
        val tick = SampleTick().also { it.server.offline = true }
        val meeting = tick.here("meeting")
        assertEquals("Prepare the team meeting", meeting.task.title)
        assertEquals(listOf("room", "agenda", "figures"), meeting.kids.map { it.id })
        assertNull(meeting.parent)
        // Of an open task the completed subtasks are not listed, unless they were ticked while the panel was open.
        assertEquals(listOf("room", "agenda"), DetailData.shownKids(meeting, emptySet()).map { it.id })
        assertEquals(listOf("room", "agenda", "figures"), DetailData.shownKids(meeting, setOf("figures")).map { it.id })
    }

    @Test fun `a subtask knows its parent, and a completed task shows all its subtasks`() {
        val tick = SampleTick().also { it.server.offline = true }
        val bread = tick.here("bread")
        assertEquals("shopping", bread.parent?.id)
        assertEquals(emptyList<Task>(), bread.kids)
        val holiday = tick.here("holiday")
        assertTrue(holiday.task.done)
        assertEquals(listOf("tickets"), DetailData.shownKids(holiday, emptySet()).map { it.id })
    }

    @Test fun `a ticked task stays, a deleted or unknown task is gone`() {
        val tick = SampleTick().also { it.server.offline = true }
        assertEquals(Loaded.Gone, tick.detail("no-such-task"))
        runBlocking { tick.repo.setDone("passport") }
        assertTrue(tick.here("passport").task.done)
        runBlocking { tick.repo.deleteTask("passport") }
        assertEquals(Loaded.Gone, tick.detail("passport"))
        // A subtask goes with its parent.
        runBlocking { tick.repo.deleteTask("shopping") }
        assertEquals(Loaded.Gone, tick.detail("milk"))
    }

    @Test fun `a change that comes in changes the task that is shown`() {
        val tick = SampleTick().also { it.server.offline = true }
        runBlocking { tick.repo.editTask("call", buildJsonObject { put("title", "Call Sanne tonight") }) }
        assertEquals("Call Sanne tonight", tick.here("call").task.title)
    }

    @Test fun `deleting asks differently for a task someone else also has`() {
        assertFalse(DetailData.shared(task()))
        assertFalse(DetailData.shared(task("share" to null, "shared_list" to null)))
        assertTrue(DetailData.shared(task("share" to buildJsonObject { put("id", "s1") })))
        assertTrue(DetailData.shared(task("shared_list" to buildJsonObject { put("owner", "Sanne") })))
    }

    // ---------- the status line ----------

    @Test fun `the status line says what happened to the last change`() {
        val idle = SyncState()
        assertNull("nothing changed in this visit", DetailData.status(typing = false, changed = false, sync = idle.copy(waiting = 3)))
        assertEquals(R.string.detail_saving, DetailData.status(typing = true, changed = false, sync = idle))
        assertEquals(R.string.detail_saved, DetailData.status(typing = false, changed = true, sync = idle))
        assertEquals(R.string.detail_saving, DetailData.status(typing = false, changed = true, sync = idle.copy(waiting = 1, syncing = true)))
        assertEquals(R.string.detail_saved_offline, DetailData.status(typing = false, changed = true, sync = idle.copy(waiting = 1, offline = true, syncing = true)))
        assertEquals(R.string.detail_saved_offline, DetailData.status(typing = false, changed = true, sync = idle.copy(waiting = 1)))
    }

    // ---------- Add to calendar ----------

    @Test fun `Add to calendar makes an appointment of half an hour, or as long as the task takes`() {
        assertNull("no time, no appointment", DetailCalendar.event(task()))
        val plain = DetailCalendar.event(task("remind_at" to "2030-01-11T14:00:00.000Z"))!!
        assertEquals("Call Sam", plain.title)
        assertEquals(Instant.parse("2030-01-11T14:00:00Z"), plain.start)
        assertEquals(Instant.parse("2030-01-11T14:30:00Z"), plain.end)
        assertEquals(Instant.parse("2030-01-11T15:15:00Z"), DetailCalendar.event(task("remind_at" to "2030-01-11T14:00:00.000Z", "duration_min" to 75))!!.end)
        assertEquals(Instant.parse("2030-01-11T14:30:00Z"), DetailCalendar.event(task("remind_at" to "2030-01-11T14:00:00.000Z", "duration_min" to "75"))!!.end)
    }

    @Test fun `the calendar app gets the title and the times, nothing else`() {
        val intent = DetailCalendar.insert(DetailCalendar.event(task("remind_at" to "2030-01-11T14:00:00.000Z"))!!)
        assertEquals(Intent.ACTION_INSERT, intent.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, intent.data)
        assertEquals("Call Sam", intent.getStringExtra(CalendarContract.Events.TITLE))
        assertEquals(Instant.parse("2030-01-11T14:00:00Z").toEpochMilli(), intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0))
        assertEquals(Instant.parse("2030-01-11T14:30:00Z").toEpochMilli(), intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, 0))
        assertEquals(setOf(CalendarContract.Events.TITLE, CalendarContract.EXTRA_EVENT_BEGIN_TIME, CalendarContract.EXTRA_EVENT_END_TIME), intent.extras!!.keySet())
    }
}
