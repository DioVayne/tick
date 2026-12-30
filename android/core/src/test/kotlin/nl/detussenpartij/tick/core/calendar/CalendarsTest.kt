package nl.detussenpartij.tick.core.calendar

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.logic.BusyChoice
import nl.detussenpartij.tick.logic.Appointments
import nl.detussenpartij.tick.logic.CalendarSource
import nl.detussenpartij.tick.logic.TaskCalendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * [Calendars]: the appointments of the linked calendars through the repository. Reading the answer is `take` in
 * public/agenda.js (its cases are in `AppointmentsTest`, after test/kalender-afspraken.test.ts and
 * test/agenda-bron.test.ts); fetching is `loadBusy` and `setFreeTitle` there, against the routes of src/calendar.ts
 * (test/agenda-api.test.ts). Keeping the answer on the phone is the app's own.
 */
class CalendarsTest {
    private val one = """{"feeds":[{"id":"f1","name":"Work","color":null,"info":false}],"events":[
        {"feed":"f1","title":"Stand-up","start":"2030-01-09T08:00:00.000Z","end":"2030-01-09T08:30:00.000Z","allDay":false,"free":false},
        {"feed":"f1","title":"Weekend away","start":"2030-01-11T23:00:00.000Z","end":"2030-01-13T23:00:00.000Z","allDay":true,"free":false}
      ],"freeTitles":["Weekend away"]}"""
    private val two = """{"feeds":[{"id":"f1","name":" Work ","color":5,"info":false},{"id":"f2","name":"","color":"#A1B2C3","info":true}],"events":[
        {"feed":"f2","title":"School trip","start":"2030-01-09T08:00:00.000Z","end":"2030-01-09T14:00:00.000Z","allDay":false,"free":true,"info":true},
        {"feed":"f1","title":"","start":"bad","end":"2030-01-09T14:00:00.000Z","allDay":false,"free":false}
      ],"freeTitles":[]}"""

    private fun rig(answer: String? = one) = Rig().also { rig ->
        runBlocking { rig.repo.refresh() }
        rig.transport.clear()
        var body = answer
        rig.server.intercept = { r ->
            when {
                !r.line().contains("/api/calendar/") -> null
                body == null -> refusal(404, "err.not_found")
                r.line() == "PUT /api/calendar/free" -> json(one.replace("""["Weekend away"]""", "[]")).also { body = it.body }
                else -> json(body!!)
            }
        }
    }

    private suspend fun Rig.calendar() = repo.calendars.state.first()

    @Test fun `the server's answer as the app shows it`() {
        val s = Calendars.state(json(one).let { nl.detussenpartij.tick.core.net.TickJson.parseToJsonElement(it.body) as kotlinx.serialization.json.JsonObject }, 5L)
        assertTrue(s.loaded)
        assertTrue(s.linked)
        assertEquals(5L, s.at)
        assertEquals("one calendar is linked", 1, s.calendars)
        assertEquals(listOf("Stand-up", "Weekend away"), s.events!!.map { it.title })
        assertEquals(Instant.parse("2030-01-09T08:00:00Z"), s.events!![0].start)
        // Marked in Tick: it does not count as busy and can be put back; one calendar has no source of its own.
        assertEquals(listOf(BusyChoice.MARK, BusyChoice.UNMARK), s.events!!.map(Appointments::choice))
        assertTrue(s.events!![1].allDay)
        assertNull(s.sourceOf(s.events!![0]))
    }

    @Test fun `two calendars have a name and a colour each, and what cannot be read is left out`() {
        val s = Calendars.state(nl.detussenpartij.tick.core.net.TickJson.parseToJsonElement(two) as kotlinx.serialization.json.JsonObject, null)
        assertEquals(listOf(CalendarSource("f1", "Work", 5), CalendarSource("f2", "", null, "#a1b2c3")), s.sources.values.toList())
        assertEquals(2, s.calendars)
        val trip = s.events!!.single()
        assertTrue(trip.info && trip.free)
        assertEquals(BusyChoice.FEED, Appointments.choice(trip))
        assertEquals(2, s.numberOf(s.sourceOf(trip)!!))
    }

    /** An older or a newer server, or one that is simply wrong: what can be read is shown, the rest is left out. */
    @Test fun `an answer with parts missing, of another kind or unknown is read as far as it goes`() {
        fun read(text: String) = Calendars.state(nl.detussenpartij.tick.core.net.TickJson.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject, 1L)
        // Nothing at all, and every part of another kind.
        for (text in listOf("{}", """{"feeds":"none","events":{"a":1},"freeTitles":7}""", """{"feeds":null,"events":null,"freeTitles":null,"new":{"deep":[1,2]}}""")) {
            val s = read(text)
            assertTrue(text, s.loaded && !s.linked)
            assertEquals(text, emptyList<String>(), s.events.orEmpty().map { it.title })
        }
        val s = read(
            """{"feeds":[null,5,"text",{"name":"no id"},{"id":"a","name":null,"color":"red","info":"yes","extra":{"x":1}},{"id":"b","name":7,"color":{},"info":null}],
            "events":[null,"text",3,[],
              {"feed":"a","title":"Good","start":"2030-01-09T08:00:00.000Z","end":"2030-01-09T09:00:00.000Z","allDay":false,"free":false,"new":[1]},
              {"feed":null,"title":null,"start":"2030-01-09T10:00:00.000Z","end":"2030-01-09T11:00:00.000Z"},
              {"feed":"gone","title":"Of a calendar that is not there","start":"2030-01-09T10:00:00.000Z","end":"2030-01-09T11:00:00.000Z","allDay":"true","free":1},
              {"feed":"a","title":"Ends before it starts","start":"2030-01-09T12:00:00.000Z","end":"2030-01-09T11:00:00.000Z"},
              {"feed":"a","title":"No start","end":"2030-01-09T11:00:00.000Z"},
              {"feed":"a","title":"No end","start":"2030-01-09T11:00:00.000Z"},
              {"feed":"a","title":"Not a time","start":"tomorrow","end":"later"},
              {"feed":"a","title":"A number","start":1893492000000,"end":1893495600000},
              {"feed":"a","title":{"not":"text"},"start":"2030-01-09T13:00:00.000Z","end":"2030-01-09T14:00:00.000Z"}],
            "freeTitles":["Good",null,5,{"a":1}],"somethingNew":true}""",
        )
        assertTrue(s.loaded && s.linked)
        assertEquals(listOf("a", "b"), s.sources.keys.toList())
        // Every appointment that has a start and an end is there, whatever else it lacks; none stops the reading.
        val titles = s.events!!.map { it.title }
        assertTrue(titles.toString(), titles.containsAll(listOf("Good", "Of a calendar that is not there", "Ends before it starts")))
        assertTrue(titles.toString(), titles.none { it in setOf("No start", "No end", "Not a time") })
        assertTrue(s.events!!.first { it.title == "Good" }.marked)
        // And the day they are on can be worked out, also for the one that ends before it starts.
        val zone = java.time.ZoneId.of("Europe/Amsterdam")
        val day = Appointments.byDay(s.events!!, Instant.parse("2030-01-08T23:00:00Z"), Instant.parse("2030-01-09T23:00:00Z"), zone).values.flatten()
        assertEquals(s.events!!.size, day.size)
    }

    @Test fun `nothing is known until the server answered, and no linked calendar is an answer too`() = runBlocking {
        val rig = rig("""{"feeds":[],"events":[],"freeTitles":[]}""")
        assertEquals(CalendarState.NONE, rig.calendar())
        assertEquals(CalendarLoad.OK, rig.repo.calendars.refresh())
        val s = rig.calendar()
        assertTrue(s.loaded)
        assertFalse(s.linked)
        assertEquals(listOf("POST /api/calendar/refresh"), rig.transport.lines())
    }

    @Test fun `what the server gave is kept - without a connection it is still there`() = runBlocking {
        val rig = rig()
        assertNull(rig.repo.calendars.lastLoad.value)
        assertEquals(CalendarLoad.OK, rig.repo.calendars.refresh(renew = false))
        assertEquals(CalendarLoad.OK, rig.repo.calendars.lastLoad.value)
        assertEquals(listOf("GET /api/calendar/events"), rig.transport.lines())
        val before = rig.calendar()
        assertEquals(2, before.events!!.size)
        assertEquals(rig.now, before.at)
        rig.server.offline = true
        rig.now += 20 * 60_000L
        assertEquals(CalendarLoad.OFFLINE, rig.repo.calendars.refresh())
        assertEquals(before, rig.calendar())
        // A screen can say that what it shows may be old.
        assertEquals(CalendarLoad.OFFLINE, rig.repo.calendars.lastLoad.value)
        // The server fails: also then what there was.
        rig.server.offline = false
        rig.server.intercept = { r -> if ("/api/calendar/" in r.line()) json("oops", 500) else null }
        assertEquals(CalendarLoad.FAILED, rig.repo.calendars.refresh())
        assertEquals(before, rig.calendar())
    }

    @Test fun `a Tick without calendars answers 404 - nothing is kept and the tasks go on`() = runBlocking {
        val rig = rig(null)
        assertEquals(CalendarLoad.OFF, rig.repo.calendars.refresh())
        assertEquals(CalendarState.NONE, rig.calendar())
        assertNull(rig.store.read { it.meta(Calendars.KEY) })
    }

    @Test fun `the same answer again writes nothing new, so no screen is drawn again`() = runBlocking {
        val rig = rig()
        rig.repo.calendars.refresh()
        val kept = rig.store.read { it.meta(Calendars.KEY) }
        rig.now += 30_000L
        rig.repo.calendars.refresh()
        assertEquals(kept, rig.store.read { it.meta(Calendars.KEY) })
        // Later only the moment moves on: what the screens show stays equal but for that.
        rig.now += 16 * 60_000L
        val before = rig.calendar()
        rig.repo.calendars.refresh()
        assertEquals(before.copy(at = rig.now), rig.calendar())
    }

    @Test fun `an answer of another account is never shown`() = runBlocking {
        val rig = rig()
        rig.repo.calendars.refresh()
        val kept = rig.store.read { it.meta(Calendars.KEY) }
        assertTrue(Calendars.read(kept, rig.store.read { it.meta(Meta.OWNER) }).linked)
        assertEquals(CalendarState.NONE, Calendars.read(kept, "https://tick.test|someone-else"))
        assertEquals(CalendarState.NONE, Calendars.read(kept, null))
        assertEquals(CalendarState.NONE, Calendars.read("not json", "x"))
        // Logging out takes it off the phone with everything else.
        rig.repo.logout(agreed = 99)
        assertNull(rig.store.read { it.meta(Calendars.KEY) })
        assertEquals(CalendarState.NONE, rig.calendar())
    }

    @Test fun `doesn't count as busy is asked of the server, and its answer is the new state`() = runBlocking {
        val rig = rig()
        rig.repo.calendars.refresh()
        rig.transport.clear()
        assertEquals(Online.Ok(1), rig.repo.calendars.setFree("Weekend away", false))
        val sent = rig.transport.requests.single()
        assertEquals("PUT /api/calendar/free", sent.line())
        assertEquals("""{"title":"Weekend away","free":false}""", sent.body)
        assertEquals(listOf(BusyChoice.MARK, BusyChoice.MARK), rig.calendar().events!!.map(Appointments::choice))
    }

    @Test fun `a server that only takes that from the web app says so, and nothing changes`() = runBlocking {
        val rig = rig()
        rig.repo.calendars.refresh()
        val before = rig.calendar()
        rig.server.intercept = { r -> if (r.line() == "PUT /api/calendar/free") refusal(403, "err.forbidden", "Not allowed with this sign-in") else null }
        assertEquals(Online.Refused("err.forbidden", "Not allowed with this sign-in"), rig.repo.calendars.setFree("Stand-up", true))
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.calendars.setFree("Stand-up", true))
        assertEquals(before, rig.calendar())
    }

    // ---------- where the calendars come from ----------

    private val listed = one.dropLast(1) + ""","list":[
        {"id":"f1","name":"Work","host":"","created_at":"2030-01-01T09:00:00.000Z","fetched_at":"2030-01-07T08:00:00.000Z","status":"ok","error":null,"events":2,"color":null,"info":false,"source":"phone","device":"Pixel 9","ok_at":"2030-01-07T08:00:00.000Z"}]}"""

    private suspend fun Rig.linked() = repo.calendars.linked.first()

    @Test fun `only a refresh says where the calendars come from, and that stays when the appointments are fetched again`() = runBlocking {
        val rig = rig()
        rig.repo.calendars.refresh(renew = false)
        assertNull("not said yet", rig.linked().list)
        rig.server.intercept = { r -> if (r.line().startsWith("POST /api/calendar/refresh")) json(listed) else if ("/api/calendar/" in r.line()) json(one) else null }
        rig.repo.calendars.refresh()
        val said = rig.now
        val seen = Instant.parse("2030-01-07T08:00:00Z").toEpochMilli()
        assertEquals(listOf(LinkedCalendar("f1", "Work", "Pixel 9", "", seen, seen)), rig.linked().list)
        rig.now += 20 * 60_000L
        rig.repo.calendars.refresh(renew = false)
        val later = rig.linked()
        assertEquals(1, later.list!!.size)
        assertEquals(said, later.at)
        assertEquals(rig.now, later.eventsAt)
        assertEquals(listOf("Stand-up", "Weekend away"), later.events.getValue("f1").map { it.title })
        // Gone from the newest answer: gone, whatever the older list says.
        rig.server.intercept = { r -> if ("/api/calendar/" in r.line()) json("""{"feeds":[],"events":[],"freeTitles":[]}""") else null }
        rig.repo.calendars.refresh(renew = false)
        assertEquals(emptyList<LinkedCalendar>(), rig.linked().list)
        assertEquals(LinkedCalendars.NONE, Calendars.linked(rig.store.read { it.meta(Calendars.KEY) }, "somebody else"))
    }

    @Test fun `when a calendar last came in is read as the server means it`() {
        fun one(fields: String) = Calendars.linked("""{"owner":"me","at":5,"listAt":5,"answer":{"feeds":[{"id":"f"}],"events":[]},"list":[{"id":"f","name":"Work","created_at":"2030-01-01T00:00:00.000Z",$fields}]}""", "me").list!!.single()
        fun day(n: Int) = Instant.parse("2030-01-0${n}T00:00:00Z").toEpochMilli()
        // Made, and nothing ever came: silent since it was made, as the server counts.
        one(""""source":"phone","device":"Pixel","ok_at":null,"fetched_at":null""").let { assertEquals(null to day(1), it.sentAt to it.newest) }
        // An address with nothing new only gets a new "fetched"; one that fails too, and that is no sign of life.
        one(""""source":"ical","host":"x.test","status":"ok","ok_at":"2030-01-02T00:00:00.000Z","fetched_at":"2030-01-05T00:00:00.000Z"""").let { assertEquals(day(5) to day(5), it.sentAt to it.newest); assertNull(it.device) }
        one(""""source":"ical","host":"x.test","status":"error","ok_at":"2030-01-02T00:00:00.000Z","fetched_at":"2030-01-05T00:00:00.000Z"""").let { assertEquals(day(2) to day(2), it.sentAt to it.newest) }
    }

    @Test fun `a calendar that is not there any more is removed, a refusal says why`() = runBlocking {
        val rig = rig()
        var answer = json("""{"ok":true}""")
        rig.server.intercept = { answer }
        assertEquals(Online.Ok(1), rig.repo.calendars.unlink("f1"))
        assertEquals(listOf("DELETE /api/calendar/feeds/f1"), rig.transport.lines())
        answer = refusal(404, "err.not_found")
        assertTrue(rig.repo.calendars.unlink("f1") is Online.Ok)
        answer = refusal(409, "err.calendar_phone_active")
        assertEquals("err.calendar_phone_active", (rig.repo.calendars.unlink("f1") as Online.Refused).key)
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.calendars.unlink("f1"))
    }

    /** `tasksByDay` in public/calendar.js through the app's own task: a weekly task stands on its coming days too. */
    @Test fun `a task on the calendar brings its reminder and its rhythm`() {
        val zone = ZoneId.of("Europe/Amsterdam")
        val plain = TaskOnCalendar(task("a", "remind_at" to str("2030-01-09T08:00:00.000Z")).asTask())
        assertNull(plain.repeat)
        assertEquals(Instant.parse("2030-01-09T08:00:00Z"), plain.remindAt)
        val weekly = TaskOnCalendar(
            task(
                "w", "remind_at" to str("2030-01-09T08:00:00.000Z"),
                "repeat" to nl.detussenpartij.tick.core.net.TickJson.parseToJsonElement("""{"rule":"FREQ=WEEKLY","start":"2030-01-02T08:00:00.000Z","at":"2030-01-09T08:00:00.000Z"}"""),
            ).asTask(),
        )
        assertEquals(Instant.parse("2030-01-09T08:00:00Z"), weekly.repeat!!.at)
        val days = TaskCalendar.tasksByDay(listOf(plain, weekly), Instant.parse("2030-01-01T00:00:00Z"), Instant.parse("2030-01-31T00:00:00Z"), zone)
        assertEquals(listOf("2030-01-09", "2030-01-16", "2030-01-23", "2030-01-30"), days.keys.map { it.toString() }.sorted())
        assertEquals(listOf("a", "w"), days.getValue(java.time.LocalDate.of(2030, 1, 9)).map { it.task.task.id })
        assertEquals("w", days.getValue(java.time.LocalDate.of(2030, 1, 16)).single().task.task.json.text("id"))
    }

}
