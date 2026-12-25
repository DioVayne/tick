package nl.detussenpartij.tick.core.model

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.logic.Today
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class TaskTest {
    /** A task as `present` in src/index.ts gives it today, plus a field this version of the app has never heard of. */
    private val full = """
        {"id":"7b0c1a52-1111-4222-8333-444455556666","user_id":"u1","title":"Water the plants","description":"**all** of them","list":"Home",
         "parent_id":null,"position":-3000000,"remind_at":"2030-01-07T08:00:00.000Z","notified":false,"done":false,"done_at":null,"source":"app",
         "created_at":"2029-12-01T10:00:00.000Z","updated_at":"2029-12-02T10:00:00.000Z","deleted_at":null,"pinned":true,"reviewed_at":null,
         "shared_list":null,"done_by":null,"claimed_by":{"id":"u2","name":"Alex"},"added_by":null,"duration_min":15,"duration_source":"ai",
         "location":{"name":"Garden centre","lat":52.1,"lng":5.2,"radius":150,"trigger":"leave","more":[{"name":"Other","lat":1,"lng":2}]},
         "location_notified":true,"repeat":{"rule":"FREQ=WEEKLY;BYDAY=MO","start":"2029-12-03T08:00:00.000Z","at":"2030-01-07T08:00:00.000Z"},
         "sub_done":2,"watch":false,"share":{"role":"owner","people":[{"id":"u2","name":"Alex"}]},"copies":null,"attachments":1,
         "conditions":"all","trigger_at":null,"cond_wait":true,"ha_wait":false,"from_the_future":{"anything":[1,2,3]}}
    """.trimIndent()

    @Test fun `reads what the screens need and keeps everything the server sent`() {
        val t = Task.fromRaw(full)!!
        assertEquals("7b0c1a52-1111-4222-8333-444455556666", t.id)
        assertEquals("Water the plants", t.title)
        assertEquals("**all** of them", t.description)
        assertEquals("Home", t.list)
        assertNull(t.parentId)
        assertFalse(t.isSubtask)
        assertEquals(-3_000_000.0, t.position, 0.0)
        assertTrue(t.pinned)
        assertFalse(t.done)
        assertNull(t.doneAt)
        assertEquals(Instant.parse("2030-01-07T08:00:00Z"), t.remindAt)
        assertEquals(Repeat("FREQ=WEEKLY;BYDAY=MO", "2029-12-03T08:00:00.000Z", "2030-01-07T08:00:00.000Z"), t.repeat)
        assertEquals(Place("Garden centre", 52.1, 5.2, 150.0, "leave"), t.location)
        assertTrue(t.locationNotified)
        assertFalse(t.deleted)
        assertEquals(2, t.subDone)
        assertTrue(t.condWait)

        // Nothing is lost: the unknown field, and the parts the app does not model, are all still there.
        assertEquals(TickJson.parseToJsonElement(full), t.json)
        assertEquals("Alex", t.json.child("claimed_by")!!.text("name"))
        assertEquals("""{"anything":[1,2,3]}""", t.json["from_the_future"].toString())
    }

    @Test fun `an edit changes the read fields and leaves the rest of the JSON alone`() {
        val t = Task.fromRaw(full)!!
        val e = t.edit {
            put("title", JsonPrimitive("Water the cactus"))
            put("remind_at", JsonNull)
            put("done", JsonPrimitive(true))
            put("done_at", JsonPrimitive("2030-01-07T09:30:00.000Z"))
        }
        assertEquals("Water the cactus", e.title)
        assertNull(e.remindAt)
        assertTrue(e.done)
        assertEquals(Instant.parse("2030-01-07T09:30:00Z"), e.doneAt)
        assertEquals(t.json - setOf("title", "remind_at", "done", "done_at"), e.json - setOf("title", "remind_at", "done", "done_at"))
        assertEquals("the original is untouched", "Water the plants", t.title)
        assertEquals(e, Task.fromRaw(e.raw))
    }

    @Test fun `little is needed - only an id`() {
        val t = Task.fromRaw("""{"id":"a"}""")!!
        assertEquals("", t.title)
        assertEquals(Task.INBOX, t.list)
        assertEquals(0.0, t.position, 0.0)
        assertFalse(t.done || t.pinned || t.deleted || t.condWait || t.notified)
        assertNull(t.repeat)
        assertNull(t.location)
        assertNull(Task.fromRaw("""{"title":"no id"}"""))
        assertNull(Task.fromRaw("[]"))
        assertNull(Task.fromRaw("not json"))
        // Rows from before the server presented booleans: 1 and 0.
        assertTrue(Task.fromRaw("""{"id":"a","done":1,"pinned":0}""")!!.done)
        // A rhythm or place that is incomplete is none.
        assertNull(Task.fromRaw("""{"id":"a","repeat":{"rule":"FREQ=DAILY"},"location":{"name":"x"}}""")!!.repeat)
    }

    @Test fun `a task is a TodayTask - the Today rules of logic take it as it is`() {
        val zone = ZoneId.of("Europe/Amsterdam")
        val now = Instant.parse("2030-01-07T12:00:00Z")
        val today = Task.fromRaw("""{"id":"a","remind_at":"2030-01-07T08:00:00.000Z"}""")!!
        val tomorrow = Task.fromRaw("""{"id":"b","remind_at":"2030-01-08T08:00:00.000Z"}""")!!
        val trashed = Task.fromRaw("""{"id":"c","remind_at":"2030-01-07T08:00:00.000Z","deleted_at":"2030-01-07T09:00:00.000Z"}""")!!
        val sections = Today.sections(listOf(today, tomorrow, trashed), emptySet(), now, zone)
        assertEquals(listOf(today), sections.today)
        assertEquals(emptyList<Task>(), sections.late)
    }

    @Test fun `times are written as the server writes them`() {
        assertEquals("2030-01-07T09:00:00.000Z", IsoTime.format(Instant.parse("2030-01-07T09:00:00Z")))
        assertEquals("2030-01-07T09:00:00.120Z", IsoTime.format(Instant.parse("2030-01-07T09:00:00.120Z").toEpochMilli()))
        assertEquals(Instant.parse("2030-01-07T09:00:00Z"), IsoTime.parse("2030-01-07T10:00:00+01:00"))
        assertEquals(IsoTime.ms("2030-01-07T09:00:00Z"), IsoTime.ms("2030-01-07T09:00:00.000Z"))
        assertNull(IsoTime.parse(null))
        assertNull(IsoTime.parse("tomorrow"))
    }

    /** As `Date.parse` in the web app; and `toEpochMilli` would fail on a moment hundreds of millions of years away. */
    @Test fun `a moment outside what JavaScript can hold is no moment`() {
        assertEquals(8_640_000_000_000_000L, IsoTime.ms("+275760-09-13T00:00:00.000Z"))
        assertEquals(-8_640_000_000_000_000L, IsoTime.ms("-271821-04-20T00:00:00.000Z"))
        for (text in listOf("+275760-09-13T00:00:01.000Z", "+275760-09-14T00:00:00.000Z", "+999999999-12-31T23:59:59Z", "-999999999-01-01T00:00:00Z", "-271821-04-19T23:59:59.999Z")) {
            assertNull(text, IsoTime.parse(text))
            assertNull(text, IsoTime.ms(text))
        }
        // A task or an appointment with such a moment is one without it, not the end of the list.
        val far = Task.fromJson(TickJson.parseToJsonElement("""{"id":"a","title":"Far","list":"Home","position":1,"remind_at":"+999999999-12-31T23:59:59Z"}""") as JsonObject)!!
        assertNull(far.remindAt)
    }

    @Test fun `a list from the server keeps its JSON`() {
        val raw = """{"name":"Home","open":3,"id":"L1","shared":{"owner":"u1","members":[]},"review":false}"""
        val l = TaskList.fromJson(TickJson.parseToJsonElement(raw) as JsonObject)!!
        assertEquals(TaskList("Home", "L1", 3, shared = true, raw = raw), l)
        assertFalse(l.isInbox)
        assertNull(TaskList.fromJson(JsonObject(emptyMap())))
        assertEquals("""{"name":"New","open":0}""", TaskList.toJson(TaskList("New")).toString())
    }
}
