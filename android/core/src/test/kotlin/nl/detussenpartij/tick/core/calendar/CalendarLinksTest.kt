package nl.detussenpartij.tick.core.calendar

import nl.detussenpartij.tick.core.calendar.CalendarLink.Kind
import nl.detussenpartij.tick.core.calendar.CalendarLink.Proof
import nl.detussenpartij.tick.logic.Appointment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Which calendar of the phone is in Tick already ([SameCalendar]), and what the app says about it ([LinkPlan]). The
 * rule behind every case: a calendar may be there twice, but it is never left out while something of it is not in Tick
 * without that being said.
 */
class CalendarLinksTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val now = Instant.parse("2030-03-11T09:00:00Z").toEpochMilli() // the clock goes forward on 31 March
    private val here = "Google Pixel 9"

    private fun at(title: String, days: Int, h: Int = 1) = Entry(title, now + days * day + h * hour, now + days * day + (h + 1) * hour, false)
    private fun weekly(title: String, first: Int) = (0..5).map { at(title, first + 7 * it) }.filter { it.start < now + 41 * day }
    private fun whole(title: String, days: Int) = LocalDate.of(2030, 3, 11).plusDays(days.toLong()).let { SameCalendar.days(title, it, it.plusDays(1), zone) }

    /** Three one-off appointments, a weekly one and a whole day: a calendar as people have them. */
    private val work = listOf(at("Dentist", 2), at("Lunch with Alex", 3), at("Review", 9)) + weekly("Stand-up", 1) + whole("Day off", 4)

    private fun appointment(feed: String, e: Entry) = Appointment(feed, e.title, Instant.ofEpochMilli(e.start), Instant.ofEpochMilli(e.end), e.allDay, false)

    private fun feed(id: String, name: String = "Work", device: String? = here, ago: Long = hour / 2, host: String = "") = LinkedCalendar(id, name, device, host, now - ago, now - ago)
    private fun linked(vararg feeds: Pair<LinkedCalendar, List<Entry>>, at: Long = now, full: Boolean = false) =
        LinkedCalendars(feeds.map { it.first }, at, feeds.associate { (f, e) -> f.id to e.map { appointment(f.id, it) } }.filterValues { it.isNotEmpty() }, at, full)

    private fun plan(
        phone: List<OnPhone>?, linked: LinkedCalendars, memory: LinkMemory = LinkMemory(), ticked: Set<String> = emptySet(),
        own: Map<String, String>? = emptyMap(), login: Long? = null, may: Boolean = true, at: Long = now,
    ) = LinkPlan.of(memory, LinkFacts(at, linked, phone, ticked, own, here, login, may))

    private fun same(mine: List<Entry>, theirs: List<Entry>, name: String = "Work", other: String = "Work") =
        SameCalendar.match(listOf(OnPhone("1", name, mine)), listOf(feed("f", other)), linked(feed("f", other) to theirs), now).isNotEmpty()

    // ---------- the same calendar or not ----------

    @Test fun `the same calendar is recognised`() {
        assertTrue(same(work, work.shuffled()))
        assertTrue("what is past, or further than was sent, does not matter", same(work + at("Yesterday", -1) + at("Far", 41, 5), work))
    }

    @Test fun `the same name with other contents is another calendar`() {
        assertFalse(same(work, listOf(at("Shift Sanne", 1), at("Meeting", 2), at("Course", 5))))
        assertFalse("nothing in it", same(work, emptyList()))
    }

    @Test fun `one appointment more or less is another calendar - a team's calendar next to your own`() {
        val team = work + (1..60).map { at("Team $it", it % 40, 3) }
        assertFalse("everything of mine is in it, and still it is not mine", same(work, team))
        assertFalse(same(team, team.dropLast(1)))
        assertFalse(same(team.dropLast(1), team))
        assertFalse("one that moved", same(work, work.drop(1) + at("Dentist", 2, 4)))
        assertFalse("twice at the same moment is not once", same(work + work[0], work))
    }

    @Test fun `few appointments say too little`() {
        assertFalse("both empty", same(emptyList(), emptyList()))
        assertFalse(same(work.take(2), work.take(2)))
        assertTrue(same(work.take(3), work.take(3)))
    }

    @Test fun `only what repeats, only whole days, only public holidays or no titles say too little`() {
        val meetings = weekly("Stand-up", 1) + weekly("Retro", 2) + weekly("Planning", 3) + weekly("Demo", 4) + weekly("One on one", 5)
        assertFalse(same(meetings, meetings))
        val days = (1..20).map { whole("Holiday $it", it) }
        assertFalse(same(days, days))
        val busy = (1..20).map { at("", it) }
        assertFalse(same(busy, busy))
        val word = (1..20).map { at("Busy", it) }
        assertFalse(same(word, word))
        assertFalse("the same moments, but the other side only shares that you are busy", same(work, work.map { it.copy(title = "") }))
    }

    @Test fun `another name asks for more`() {
        assertFalse(same(work, work, other = "sam@example.com"))
        val more = work + at("Garage", 12) + at("Parents evening", 15)
        assertTrue(same(more, more, other = "sam@example.com"))
        assertFalse("no name is no name", same(work, work, name = "", other = ""))
    }

    @Test fun `titles are compared as the server keeps them`() {
        val long = "x".repeat(300)
        assertTrue(same(work.map { it.copy(title = SameCalendar.title("  ${it.title} ")) } + at(SameCalendar.title(long), 6), work + at("x".repeat(200), 6)))
    }

    @Test fun `whole days over a change of the clock, and an account in another zone`() {
        val spring = whole("Weekend away", 19).copy(end = whole("", 21).start)
        assertEquals("30 March to 1 April is 47 hours", 47 * hour, spring.end - spring.start)
        assertTrue(same(work + spring, work + spring))
        val tokyo = LocalDate.of(2030, 3, 30).let { SameCalendar.days("Weekend away", it, it.plusDays(2), ZoneId.of("Asia/Tokyo")) }
        assertFalse("the zone of the account changed since: not certain", same(work + spring, work + tokyo))
        // The same moment for a meeting after the change: in ms, so no zone comes into it.
        val meeting = LocalDateTime.of(2030, 4, 2, 10, 0).atZone(zone).toInstant().toEpochMilli().let { Entry("Board", it, it + hour, false) }
        assertTrue(same(work + meeting, work + meeting))
        // Where midnight does not exist the day starts at 01:00.
        val azores = SameCalendar.days("Holiday", LocalDate.of(2030, 3, 31), LocalDate.of(2030, 4, 1), ZoneId.of("Atlantic/Azores"))
        assertEquals(Instant.parse("2030-03-31T01:00:00Z").toEpochMilli(), azores.start)
    }

    @Test fun `a calendar that is cut off is only compared up to where it was cut`() {
        // Five hundred is what the phone sends and the server keeps.
        val many = (0 until 700).map { Entry("Slot $it", now + hour + it * 80 * 60_000L, now + 2 * hour + it * 80 * 60_000L, false) }
        val sent = many.take(500)
        val mine = OnPhone("1", "Work", many.take(500), cut = true)
        assertEquals(setOf("1"), SameCalendar.match(listOf(mine), listOf(feed("f")), linked(feed("f") to sent), now).keys)
        // The server gave its 2000 first ones of all calendars together: what is missing after that says nothing.
        val gave = work.filter { it.start < now + 20 * day }
        val other = feed("o", "Team") to (0 until 40).map { at("Team $it", it / 2) }
        val whole = linked(feed("f") to gave, other, full = true)
        assertEquals(setOf("1"), SameCalendar.match(listOf(OnPhone("1", "Work", work)), listOf(feed("f")), whole, now).keys)
        // Cut off after a week: that is too short to tell it by.
        val week = linked(feed("f") to work.filter { it.start < now + 7 * day }, feed("o") to listOf(at("Last", 7)), full = true)
        assertTrue(SameCalendar.match(listOf(OnPhone("1", "Work", work)), listOf(feed("f")), week, now).isEmpty())
    }

    @Test fun `a silent calendar is compared up to where it went, and not when that is too short`() {
        val far = at("Far", 38)
        val twelve = feed("f", ago = 12 * day)
        assertEquals("the phone now sees twelve days further", 1, SameCalendar.match(listOf(OnPhone("1", "Work", work + far)), listOf(twelve), linked(twelve to work), now).size)
        val month = feed("f", ago = 30 * day)
        assertEquals(0, SameCalendar.match(listOf(OnPhone("1", "Work", work)), listOf(month), linked(month to work), now).size)
        val never = LinkedCalendar("f", "Work", here, "", null, now)
        assertEquals(0, SameCalendar.match(listOf(OnPhone("1", "Work", work)), listOf(never), linked(never to work), now).size)
    }

    @Test fun `two equal calendars on the phone - the one with the name, or none`() {
        val more = work + at("Garage", 12) + at("Parents evening", 15)
        val a = OnPhone("1", "Work", more)
        val f = linked(feed("f") to more)
        assertEquals(setOf("1"), SameCalendar.match(listOf(a, OnPhone("2", "Copy", more)), listOf(feed("f")), f, now).keys)
        assertEquals(emptySet<String>(), SameCalendar.match(listOf(a, OnPhone("2", "Work", more)), listOf(feed("f")), f, now).keys)
        assertEquals("one that cannot be read", emptySet<String>(), SameCalendar.match(listOf(OnPhone("1", "Work", null)), listOf(feed("f")), f, now).keys)
    }

    // ---------- what the app says ----------

    private val phone = listOf(OnPhone("1", "Work", work), OnPhone("2", "Sports", listOf(at("Match", 5))))

    @Test fun `a calendar that is in Tick already says so, and through what`() {
        val plan = plan(phone, linked(feed("f") to work))
        val row = plan.rows.getValue("1")
        assertEquals(setOf("1"), plan.rows.keys)
        assertEquals(Kind.IN, row.kind)
        assertEquals(Via(here, ""), row.via)
        assertTrue(row.sameDevice)
        assertEquals(now - hour / 2, row.lastAt)
        assertNull(row.silentDays)
        assertNull("the other app is alive: nothing to take over", row.take)
        assertEquals("two days and an hour after its last sign of life", now - hour / 2 + 49 * hour, row.takeFrom)
        assertNull(plan.notice)
        assertNull("a server that cannot do it names no moment", plan(phone, linked(feed("f") to work), may = false).rows.getValue("1").takeFrom)
    }

    @Test fun `one's own calendars are never through something else`() {
        val plan = plan(phone, linked(feed("mine") to work), ticked = setOf("1"), own = mapOf("1" to "mine"))
        assertTrue(plan.rows.isEmpty() && plan.stale.isEmpty())
        // Right after the switch-over the server has not said yet which are ours: nothing is claimed about this device.
        val unsure = plan(phone, linked(feed("mine", ago = 5 * day) to work), ticked = setOf("1"), own = null)
        assertTrue(unsure.rows.isEmpty() && unsure.stale.isEmpty())
        // Of another device it is certain.
        assertEquals(Kind.TWICE, plan(phone, linked(feed("mine") to work, feed("t", device = "Tablet") to work), ticked = setOf("1"), own = null).rows.getValue("1").kind)
    }

    @Test fun `ticked here and in Tick through something else - a warning, the tick stays`() {
        val plan = plan(phone, linked(feed("mine") to work, feed("f") to work), ticked = setOf("1"), own = mapOf("1" to "mine"))
        assertEquals(Kind.TWICE, plan.rows.getValue("1").kind)
        assertEquals("f", plan.rows.getValue("1").feed)
        assertNull("nothing to do by itself", plan.takeNow)
    }

    @Test fun `a remembered calendar that moves an appointment stays recognised, and says what is not in Tick`() {
        val first = plan(phone, linked(feed("f") to work)).memory
        val moved = listOf(OnPhone("1", "Work", work.drop(1) + at("Dentist", 6)))
        val soon = plan(moved, linked(feed("f") to work), first)
        assertEquals(1, soon.rows.getValue("1").missing)
        assertFalse("the other device has a moment to send it", soon.rows.getValue("1").apart)
        val later = plan(moved, linked(feed("f", ago = 0) to work, at = now + 4 * hour), soon.memory, at = now + 4 * hour)
        assertTrue(later.rows.getValue("1").apart)
        assertEquals(CalendarNotice.Apart("Work", 1, "apart:f"), later.notice)
        // It came in: all is well again.
        val well = plan(moved, linked(feed("f", ago = 0) to moved[0].entries!!, at = now + 5 * hour), later.memory, at = now + 5 * hour)
        assertEquals(0, well.rows.getValue("1").missing)
        assertNull(well.notice)
    }

    @Test fun `two that grow apart are never silent`() {
        val memory = plan(phone, linked(feed("f") to work)).memory
        val other = listOf(OnPhone("1", "Work", (1..30).map { at("Mine $it", it) }))
        val plan = plan(other, linked(feed("f") to work), memory)
        assertEquals("in the days that can be compared", 30, plan.rows.getValue("1").missing)
        // Leave it: the Calendar is quiet, the page keeps saying it.
        val late = plan(other, linked(feed("f", ago = 0) to work, at = now + 4 * hour), plan.memory, at = now + 4 * hour)
        val left = plan(other, linked(feed("f", ago = 0) to work, at = now + 5 * hour), late.memory.copy(hidden = setOf(late.notice!!.key)), at = now + 5 * hour)
        assertNull(left.notice)
        assertTrue(left.rows.getValue("1").apart)
        // Ticked here by now: both are in Tick, and only that the name is the same is still said. It is not remembered as the same.
        val both = plan(other, linked(feed("f") to work, feed("mine") to other.single().entries!!), memory, ticked = setOf("1"), own = mapOf("1" to "mine"))
        assertEquals(Proof.NAME, both.rows.getValue("1").proof)
        assertTrue(both.memory.links.isEmpty())
        // From another device the name alone is nothing.
        val tablet = plan(phone, linked(feed("f", device = "Tablet") to work)).memory
        assertTrue(plan(other, linked(feed("f", device = "Tablet") to work, feed("mine") to other.single().entries!!), tablet, ticked = setOf("1"), own = mapOf("1" to "mine")).rows.isEmpty())
    }

    @Test fun `a calendar that fell away is asked about, on the page and in the Calendar`() {
        val memory = plan(phone, linked(feed("f", device = "Tablet") to work)).memory
        val plan = plan(phone, linked(), memory)
        assertEquals(Kind.GONE, plan.rows.getValue("1").kind)
        assertEquals(CalendarNotice.Gone("1", plan.rows.getValue("1")), plan.notice)
        assertEquals("Tablet", plan.rows.getValue("1").via.device)
        assertEquals("it stays asked", Kind.GONE, plan(phone, linked(), plan.memory).rows.getValue("1").kind)
        assertTrue("sent from here: nothing to ask", plan(phone, linked(feed("mine") to work), memory, ticked = setOf("1"), own = mapOf("1" to "mine")).rows.isEmpty())
        assertEquals("the other device logged in again", "g", plan(phone, linked(feed("g", device = "Tablet") to work), memory).rows.getValue("1").feed)
        assertTrue("the calendar left this phone", plan(phone.drop(1), linked(), memory).memory.links.isEmpty())
        assertEquals("the phone may not be read now: still known", setOf("1"), plan(null, linked(), memory).memory.links.keys)
    }

    @Test fun `silent for two days and an hour, not before`() {
        fun row(ago: Long) = plan(phone, linked(feed("f", ago = ago) to work)).rows.getValue("1")
        assertNull(row(49 * hour - 1).silentDays)
        assertNull(row(49 * hour - 1).take)
        assertEquals(2, row(49 * hour).silentDays)
        assertEquals(Take.TAP, row(49 * hour).take)
        assertEquals(12, row(12 * day + hour).silentDays)
        val quiet = plan(phone, linked(feed("f", ago = 3 * day) to work))
        assertEquals(CalendarNotice.Silent("Work", Via(here, ""), 3, "f"), quiet.notice)
        assertNull(plan(phone, linked(feed("f", ago = 3 * day) to work), quiet.memory.copy(hidden = setOf("f"))).notice)
        // It was heard again: when it falls silent once more, that is said once more.
        assertEquals(emptySet<String>(), plan(phone, linked(feed("f") to work), quiet.memory.copy(hidden = setOf("f"))).memory.hidden)
    }

    @Test fun `one tap only when the server can be expected to allow it`() {
        val quiet = feed("f", ago = 3 * day) to work
        fun take(vararg more: Pair<LinkedCalendar, List<Entry>>, may: Boolean = true) = plan(phone, linked(quiet, *more), may = may).rows.getValue("1").take
        assertEquals(Take.TAP, take())
        assertEquals("the server cannot, or this login may not", Take.PAGE, take(may = false))
        assertEquals("a device of that name is alive, and the app cannot tell which one this is", Take.PAGE, take(feed("g", "Home", ago = hour) to emptyList()))
        assertEquals("another device does not matter", Take.TAP, take(feed("g", "Home", device = "Tablet", ago = hour) to emptyList()))
        val address = feed("f", device = null, host = "calendar.example.com", ago = 3 * day)
        assertEquals("an address is never removed by the app", Take.PAGE, plan(phone, linked(address to work)).rows.getValue("1").take)
        assertNull(plan(phone, linked(address.copy(sentAt = now, newest = now) to work)).rows.getValue("1").takeFrom)
        assertEquals("one's own calendars do not make the other device alive", Take.TAP, plan(phone, linked(quiet, feed("mine", ago = 0) to work), ticked = setOf("1"), own = mapOf("1" to "mine")).rows.getValue("1").take)
    }

    @Test fun `right after a new login it is seen that an app of this phone fell away`() {
        fun row(ago: Long, login: Long?, device: String = here) = plan(phone, linked(feed("f", device = device, ago = ago) to work), login = login).rows.getValue("1")
        val fresh = row(hour, now - 60_000)
        assertFalse("it may be alive: its last word is an hour old at most", fresh.sinceLogin)
        assertNull("and taking over now would double everything", fresh.take)
        assertEquals(now + 48 * hour, fresh.takeFrom)
        assertTrue(row(4 * hour, now - hour).sinceLogin)
        assertEquals("by hand it can be done at once", Take.PAGE, row(4 * hour, now - hour).take)
        assertFalse("it sent after the login: it stands beside this app", row(4 * hour, now - 5 * hour).sinceLogin)
        assertFalse(row(4 * hour, null).sinceLogin)
        assertFalse(row(4 * hour, now - hour, "Tablet").sinceLogin)
    }

    @Test fun `a silent calendar that is not on this phone is shown, never matched`() {
        val plan = plan(phone, linked(feed("f", "Old work", "Google Pixel 7", ago = 12 * day) to listOf(at("Something", 3))))
        assertTrue(plan.rows.isEmpty())
        assertEquals(listOf(StaleCalendar("f", "Old work", Via("Google Pixel 7", ""), 12)), plan.stale)
        assertEquals("f", plan.notice!!.key)
        assertEquals("also when the phone's calendars may not be read", 1, plan(null, linked(feed("f", "Old work", "Google Pixel 7", ago = 12 * day) to emptyList())).stale.size)
        assertTrue(plan(phone, linked(feed("f", "Old work", "Google Pixel 7", ago = hour) to emptyList())).stale.isEmpty())
    }

    // ---------- ticked here, and most likely there twice ----------

    /** This phone sends calendar "1" with [mine] in it, and another app on it sends one of the same name with [theirs]. */
    private fun double(mine: List<Entry>, theirs: List<Entry>, name: String = "Work", other: LinkedCalendar = feed("f", name), memory: LinkMemory = LinkMemory()) =
        plan(listOf(OnPhone("1", name, mine)), linked(feed("mine", name, ago = 0) to mine, other to theirs), memory, ticked = setOf("1"), own = mapOf("1" to "mine"))

    @Test fun `ticked, with the same name from this phone's other app - said, however little is in it`() {
        val holidays = listOf(whole("New Year", 5), whole("Easter", 20))
        val birthdays = (1..12).map { whole("Birthday $it", 3 * it) }
        val meetings = weekly("Stand-up", 1) + weekly("Retro", 2) + weekly("Planning", 3)
        for ((what, entries) in mapOf("holidays" to holidays, "birthdays" to birthdays, "only what repeats" to meetings, "one" to work.take(1), "none" to emptyList()))
            assertEquals(what, Kind.TWICE, double(entries, entries).rows["1"]?.kind)
        assertEquals("one side is behind", Kind.TWICE, double(work + at("New", 6), work).rows["1"]?.kind)
        assertEquals("the server never got it in", Kind.TWICE, double(work, emptyList(), other = LinkedCalendar("f", "Work", here, "", null, now)).rows["1"]?.kind)
    }

    @Test fun `one appointment that differs does not take the warning away`() {
        val first = double(work, work)
        assertEquals(Kind.TWICE to Proof.CERTAIN, first.rows["1"]?.let { it.kind to it.proof })
        val next = double(work + at("New", 6), work, memory = first.memory)
        val row = next.rows.getValue("1")
        assertEquals(Triple(Kind.TWICE, Proof.LIKELY, 1), Triple(row.kind, row.proof, row.missing))
        assertFalse("it is in Tick, from this phone", row.apart)
        // Taken away here: it was certain once, so it is in Tick through the other one, and says what that one lacks.
        val left = plan(listOf(OnPhone("1", "Work", work + at("New", 6))), linked(feed("f") to work), next.memory, own = emptyMap()).rows.getValue("1")
        assertEquals(Triple(Kind.IN, 1, false), Triple(left.kind, left.missing, left.apart))
    }

    @Test fun `what is only likely is never remembered - taken away here it is an ordinary switch, with a word beside it`() {
        val holidays = listOf(whole("New Year", 5), whole("Easter", 20))
        val mine = OnPhone("1", "Work", holidays)
        val twice = double(holidays, holidays)
        assertEquals(Proof.LIKELY, twice.rows.getValue("1").proof)
        assertTrue(twice.rows.getValue("1").mayLeave)
        assertTrue(twice.memory.links.isEmpty() && twice.maybe.isEmpty())
        // At once, with the list of before; and with the one of after.
        for (now in listOf(linked(feed("mine", ago = 0) to holidays, feed("f") to holidays), linked(feed("f") to holidays))) {
            val left = plan(listOf(mine), now, twice.memory, own = emptyMap())
            assertTrue("${left.rows}", left.rows.isEmpty())
            assertEquals(mapOf("1" to Via(here, "")), left.maybe)
            assertNull(left.notice)
            assertNull(left.takeNow)
            val gone = plan(listOf(mine), linked(), left.memory, own = emptyMap())
            assertTrue("never asked about", gone.rows.isEmpty() && gone.maybe.isEmpty() && gone.notice == null)
        }
    }

    @Test fun `the same name and nothing else the same - said in other words`() {
        val row = double((1..30).map { at("Mine $it", it) }, (1..30).map { at("Theirs $it", it) }).rows.getValue("1")
        assertEquals(Kind.TWICE to Proof.NAME, row.kind to row.proof)
        assertEquals(30, row.missing)
        assertNull("another name is another calendar", double(work.take(2), work.take(2), other = feed("f", "Home")).rows["1"])
        assertNull("no name is no name", double(work.take(1), work.take(1), name = "").rows["1"])
    }

    @Test fun `from elsewhere the name is not enough - most of it has to be the same`() {
        val tablet = feed("f", device = "Tablet")
        assertNull(double(work.take(2), work.take(2), other = tablet).rows["1"])
        assertNull(double(emptyList(), emptyList(), other = tablet).rows["1"])
        assertNull(double(work, listOf(at("Shift Sanne", 1), at("Meeting", 2), at("Course", 5)), other = tablet).rows["1"])
        assertEquals(Proof.LIKELY, double(work + at("New", 6), work, other = tablet).rows["1"]?.proof)
        val meetings = weekly("Stand-up", 1)
        assertEquals("also an address", Proof.LIKELY, double(meetings, meetings, other = feed("f", device = null, host = "calendar.example.com")).rows["1"]?.proof)
    }

    @Test fun `two of the same name on the phone - only the appointments tell which`() {
        val a = OnPhone("1", "Work", work.take(2))
        val b = OnPhone("2", "Work", listOf(at("Match", 5)))
        fun of(theirs: List<Entry>, ticked: Map<String, List<Entry>>, vararg cals: OnPhone) = plan(
            cals.toList(), linked(*ticked.map { (cal, e) -> feed("own$cal", ago = 0) to e }.toTypedArray(), feed("f") to theirs), ticked = ticked.keys, own = ticked.keys.associateWith { "own$it" },
        )
        val both = mapOf("1" to a.entries!!, "2" to b.entries!!)
        assertEquals(setOf("2"), of(b.entries!!, both, a, b).rows.keys)
        assertTrue("neither", of(listOf(at("Other", 3)), both, a, b).rows.isEmpty())
        assertTrue("both alike", of(a.entries!!, mapOf("1" to a.entries!!, "2" to a.entries!!), a, OnPhone("2", "Work", a.entries)).rows.isEmpty())
        // One ticked, and the other of that name not: it may be that one.
        val one = of(emptyList(), mapOf("1" to a.entries!!), a, b)
        assertTrue(one.rows.isEmpty() && one.maybe.isEmpty())
        val known = LinkPlan.of(one.memory, LinkFacts(now, linked(feed("own1", ago = 0) to a.entries!!, feed("f") to emptyList()), null, setOf("1"), mapOf("1" to "own1"), here, null, true))
        assertTrue("also without looking at the phone", known.rows.isEmpty())
    }

    @Test fun `without reading the phone, and without a fresh answer, it is still said`() {
        val e = work.take(1)
        val at = now + 5 * hour
        val plan = plan(null, linked(feed("mine", ago = 0) to e, feed("f") to e), ticked = setOf("1"), own = mapOf("1" to "mine"), at = at)
        assertEquals(Kind.TWICE to Proof.LIKELY, plan.rows["1"]?.let { it.kind to it.proof })
        assertTrue("which ones are ours is not known yet", plan(null, linked(feed("mine", ago = 0) to e, feed("f") to e), ticked = setOf("1"), own = null).rows.isEmpty())
    }

    @Test fun `a silent one that is only likely - not this phone's one to take away, and not one tap to remove the other`() {
        val row = double(work.take(1), work.take(1), other = feed("f", ago = 3 * day)).rows.getValue("1")
        assertEquals(3, row.silentDays)
        assertFalse(row.mayLeave)
        assertEquals(Take.PAGE, row.take)
        val certain = double(work, work, other = feed("f", ago = 3 * day)).rows.getValue("1")
        assertEquals(false to Take.TAP, certain.mayLeave to certain.take)
    }

    @Test fun `not ticked and not proven - an ordinary switch with a word beside it, and only for this phone's name`() {
        val sports = phone[1].entries!!
        val plan = plan(phone, linked(feed("f", "Sports") to sports))
        assertTrue(plan.rows.isEmpty() && plan.memory.links.isEmpty())
        assertEquals(mapOf("2" to Via(here, "")), plan.maybe)
        assertNull(plan.notice)
        assertEquals("it is not counted as one", 0, plan.extra)
        assertTrue(plan(phone, linked(feed("f", "Sports", device = "Tablet") to sports)).maybe.isEmpty())
        assertTrue("two of that name", plan(phone + OnPhone("3", "Sports", emptyList()), linked(feed("f", "Sports") to sports)).maybe.isEmpty())
        assertTrue("recognised", plan(phone, linked(feed("f") to work)).maybe.isEmpty())
    }

    @Test fun `every calendar counts once`() {
        // Nine from the other app; five from here, four of which are there already.
        val theirs = (1..9).map { feed("f$it", "Calendar $it") to listOf(whole("Day $it", it)) }
        val own = (6..10).map { feed("own$it", "Calendar $it", ago = 0) to listOf(whole("Day $it", it)) }
        val cals = (1..10).map { OnPhone("$it", "Calendar $it", listOf(whole("Day $it", it))) }
        val ticked = (6..10).associate { "$it" to "own$it" }
        val all = linked(*(theirs + own).toTypedArray())
        val plan = plan(cals, all, ticked = ticked.keys, own = ticked)
        assertEquals(setOf("6", "7", "8", "9"), plan.rows.filter { it.value.kind == Kind.TWICE }.keys)
        assertEquals(10, all.list!!.size - plan.extra)
        assertEquals("also without looking at the phone", 4, plan(null, all, ticked = ticked.keys, own = ticked).extra)
        // Through two others at once, and not from here.
        val twice = linked(feed("a", device = "Tablet") to work, feed("b") to work)
        val two = plan(phone, twice)
        assertEquals(1, two.extra)
        assertEquals("remembered", 1, plan(null, twice, two.memory).extra)
        assertEquals("one of them is gone", 0, plan(null, linked(feed("b") to work), two.memory).extra)
        assertEquals("three times is one", 2, plan(phone, linked(feed("a", device = "Tablet") to work, feed("b") to work, feed("mine") to work), ticked = setOf("1"), own = mapOf("1" to "mine")).extra)
    }

    @Test fun `right after unticking, a list of before that does not make one's own calendar another one`() {
        val before = plan(phone, linked(feed("mine", ago = 0) to work), ticked = setOf("1"), own = mapOf("1" to "mine")).memory
        // The server forgot it, and the phone still has the list in which it stands.
        val between = plan(phone, linked(feed("mine", ago = 0) to work), before, own = emptyMap())
        assertTrue("${between.rows}", between.rows.isEmpty())
        assertTrue("and then it does not say that it fell away", plan(phone, linked(), between.memory).rows.isEmpty())
    }

    // ---------- without a connection ----------

    @Test fun `without a fresh answer nothing new is recognised and nothing is said to be missing`() {
        val old = linked(feed("f") to work, at = now - 2 * hour)
        assertTrue(plan(phone, old).rows.isEmpty())
        val memory = plan(phone, linked(feed("f") to work)).memory
        val later = plan(listOf(OnPhone("1", "Work", work + at("New", 6))), linked(feed("f") to work), memory, at = now + 3 * day)
        assertEquals(Kind.IN, later.rows.getValue("1").kind)
        assertEquals(0, later.rows.getValue("1").missing)
        assertNull("silent is measured from when the server said it, not from now", later.rows.getValue("1").silentDays)
        assertEquals("the server never said where they come from", Kind.IN, plan(phone, LinkedCalendars(), memory).rows.getValue("1").kind)
    }

    // ---------- taking over ----------

    @Test fun `who went to unlink it is waited for, a day long`() {
        val before = plan(phone, linked(feed("f", ago = 3 * day) to work)).memory.copy(waiting = LinkMemory.Waiting("1", "f", now))
        assertNull("still there", plan(phone, linked(feed("f", ago = 3 * day) to work), before).takeNow)
        assertEquals("1", plan(phone, linked(), before).takeNow)
        assertNull(plan(phone, linked(at = now + 25 * hour), before, at = now + 25 * hour).takeNow)
        assertNull("sent from here by now", plan(phone, linked(feed("mine") to work), before, ticked = setOf("1"), own = mapOf("1" to "mine")).memory.waiting)
        assertNull("the calendar left this phone", plan(phone.drop(1), linked(), before).takeNow)
    }

    @Test fun `taking over that is under way keeps saying twice until the other one is gone`() {
        val both = linked(feed("mine", ago = 0) to work, feed("f", ago = 3 * day) to work.drop(1))
        val memory = LinkMemory(mapOf("1" to LinkMemory.Link("f", "Work", Via(here, ""))), taking = LinkMemory.Taking("1", "f", added = true, refused = true))
        val row = plan(phone, both, memory, ticked = setOf("1"), own = mapOf("1" to "mine")).rows.getValue("1")
        assertEquals("also though they are not equal any more", Kind.TWICE, row.kind)
        assertTrue(row.failed)
        assertEquals("and it stays offered", Take.TAP, row.take)
        assertNull("unticked by hand: called off", plan(phone, both, memory).memory.taking)
    }

    @Test fun `taking over that could not be sent yet is not there twice`() {
        val once = linked(feed("f", ago = 3 * day) to work)
        val memory = LinkMemory(mapOf("1" to LinkMemory.Link("f", "Work", Via(here, ""))), taking = LinkMemory.Taking("1", "f", added = true))
        for (own in listOf(null, emptyMap(), mapOf("2" to "x"))) assertTrue("$own", plan(phone, once, memory, ticked = setOf("1"), own = own).rows.getValue("1").unsent)
        assertFalse(plan(phone, linked(feed("mine", ago = 0) to work, feed("f", ago = 3 * day) to work), memory, ticked = setOf("1"), own = mapOf("1" to "mine")).rows.getValue("1").unsent)
    }

    @Test fun `ticked, but the server does not have it from this phone any more - not twice, and never without a word`() {
        val f = feed("f", ago = 3 * day)
        val known = LinkMemory(mapOf("1" to LinkMemory.Link("f", "Work", Via(here, ""))))
        val own = mapOf("1" to "mine")
        val one = plan(phone, linked(f to work), known, ticked = setOf("1"), own = own).rows.getValue("1")
        assertEquals(Triple(Kind.IN, Take.TAP, true), Triple(one.kind, one.take, one.unsent))
        val none = plan(phone, linked(), known, ticked = setOf("1"), own = own)
        assertEquals(Kind.GONE, none.rows.getValue("1").kind)
        assertEquals("and still when the tick is gone", Kind.GONE, plan(phone, linked(), none.memory).rows.getValue("1").kind)
        // A list from before the server took it from this phone does not say that it is gone.
        val older = LinkPlan.of(known, LinkFacts(now, linked(f to work), phone, setOf("1"), own, here, null, true, ownAt = now + 1))
        assertEquals(Kind.TWICE, older.rows.getValue("1").kind)
        assertTrue("it is there from this phone", plan(phone, linked(feed("mine") to work), known, ticked = setOf("1"), own = own).rows.isEmpty())
    }

    @Test fun `what is remembered is read back, and rubbish is nothing`() {
        val m = LinkMemory(
            mapOf("1" to LinkMemory.Link("f", "Work", Via(here, "")), "2" to LinkMemory.Link("g", "", Via(null, "x.test"), 3, 7)),
            setOf("f", "apart:g"), LinkMemory.Taking("1", "f", true, 5, true, true), LinkMemory.Waiting("2", "g", 9, 11),
            setOf("m"), mapOf("1" to setOf("f", "g")), setOf("3"),
        )
        assertEquals(m, LinkMemory.of(m.text()))
        assertEquals(LinkMemory(), LinkMemory.of(LinkMemory().text()))
        for (text in listOf("", "x", "[]", """{"links":{"1":5,"2":{}},"hidden":7,"taking":{}}""")) assertEquals(LinkMemory(), LinkMemory.of(text))
    }
}
