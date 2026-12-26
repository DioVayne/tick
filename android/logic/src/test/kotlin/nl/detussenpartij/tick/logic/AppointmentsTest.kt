package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * [Appointments] against the tests of the web app: `busyByDay`, `busyChoice` and `linkTipShown` as
 * test/kalender-afspraken.test.ts, `feedSources` as test/agenda-bron.test.ts, and `take` of public/agenda.js.
 */
class AppointmentsTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val hour = 3_600_000L
    private fun day(y: Int, m: Int, d: Int): Instant = WallClock.startOfDay(LocalDate.of(y, m, 1).plusDays(d - 1L), zone)
    private fun ev(start: Instant, end: Instant, allDay: Boolean = false) = Appointment("f", "Afspraak", start, end, allDay)
    private fun days(map: Map<LocalDate, List<DayAppointment>>) = map.keys.map { it.toString() }.sorted()

    private val from = day(2026, 11, 1)
    private val to = day(2026, 12, 1)

    // ── kalender: tikken op een afspraak (Q-40) ──

    private val trip = Appointment("f", "Weekend weg", Instant.EPOCH, Instant.ofEpochMilli(1))

    @Test fun `busy - choose doesn't count as busy`() = assertEquals(BusyChoice.MARK, Appointments.choice(trip))

    @Test fun `marked in Tick - put it back`() = assertEquals(BusyChoice.UNMARK, Appointments.choice(trip.copy(free = true, marked = true)))

    @Test fun `the calendar itself says free - an explanation only`() = assertEquals(BusyChoice.INFO, Appointments.choice(trip.copy(free = true)))

    @Test fun `without a title nothing`() = assertNull(Appointments.choice(trip.copy(title = "")))

    @Test fun `from an informational calendar always the explanation of that calendar (Q-61)`() {
        assertEquals(BusyChoice.FEED, Appointments.choice(trip.copy(free = true, info = true)))
        assertEquals(BusyChoice.FEED, Appointments.choice(trip.copy(title = "", info = true)))
    }

    // ── kalender: tip "Koppel je agenda" (Q-39) ──

    @Test fun `the tip stands when the feature is on, the server answered and no calendar is linked`() {
        assertTrue(Appointments.linkTipShown(on = true, loaded = true, linked = false, dismissed = false))
    }

    @Test fun `gone once a calendar is linked, after hiding it, without the feature, or while the server did not answer yet`() {
        assertFalse(Appointments.linkTipShown(on = true, loaded = true, linked = true, dismissed = false))
        assertFalse(Appointments.linkTipShown(on = true, loaded = true, linked = false, dismissed = true))
        assertFalse(Appointments.linkTipShown(on = false, loaded = true, linked = false, dismissed = false))
        assertFalse(Appointments.linkTipShown(on = true, loaded = false, linked = false, dismissed = false))
    }

    // ── kalender: afspraken uit een gekoppelde agenda per dag ──

    @Test fun `a plain appointment stands on one day, at its start`() {
        val start = day(2026, 11, 10).plusMillis(10 * hour)
        val map = Appointments.byDay(listOf(ev(start, start.plusMillis(hour))), from, to, zone)
        assertEquals(listOf("2026-11-10"), days(map))
        assertEquals(start, map.getValue(LocalDate.of(2026, 11, 10))[0].at)
    }

    @Test fun `over midnight - on both days, the second from the start of the day`() {
        val start = day(2026, 11, 10).plusMillis(22 * hour)
        val map = Appointments.byDay(listOf(ev(start, start.plusMillis(4 * hour))), from, to, zone)
        assertEquals(listOf("2026-11-10", "2026-11-11"), days(map))
        assertEquals(day(2026, 11, 11), map.getValue(LocalDate.of(2026, 11, 11))[0].at)
    }

    @Test fun `ends exactly at midnight - not on the next day`() {
        val start = day(2026, 11, 10).plusMillis(22 * hour)
        assertEquals(listOf("2026-11-10"), days(Appointments.byDay(listOf(ev(start, day(2026, 11, 11))), from, to, zone)))
    }

    @Test fun `whole days - the end is exclusive`() {
        val one = ev(day(2026, 11, 10), day(2026, 11, 11), allDay = true)
        assertEquals(listOf("2026-11-10"), days(Appointments.byDay(listOf(one), from, to, zone)))
        val three = ev(day(2026, 11, 10), day(2026, 11, 13), allDay = true)
        assertEquals(listOf("2026-11-10", "2026-11-11", "2026-11-12"), days(Appointments.byDay(listOf(three), from, to, zone)))
    }

    @Test fun `cut off at the part that shows, also across the end of summer time`() {
        // On 25 October 2026 the clock goes back (a day of 25 hours).
        val long = ev(day(2026, 10, 20), day(2026, 11, 3), allDay = true)
        assertEquals(listOf("2026-11-01", "2026-11-02"), days(Appointments.byDay(listOf(long), from, to, zone)))
        assertEquals(listOf("2026-10-24", "2026-10-25", "2026-10-26"), days(Appointments.byDay(listOf(long), day(2026, 10, 24), day(2026, 10, 27), zone)))
        val end = ev(day(2026, 11, 29), day(2026, 12, 5), allDay = true)
        assertEquals(listOf("2026-11-29", "2026-11-30"), days(Appointments.byDay(listOf(end), from, to, zone)))
    }

    @Test fun `outside the part that shows nothing, and an appointment without a length counts at its start`() {
        assertTrue(Appointments.byDay(listOf(ev(day(2026, 10, 1), from)), from, to, zone).isEmpty())
        assertTrue(Appointments.byDay(listOf(ev(to, to.plusMillis(hour))), from, to, zone).isEmpty())
        val at = day(2026, 11, 5).plusMillis(9 * hour)
        assertEquals(listOf("2026-11-05"), days(Appointments.byDay(listOf(ev(at, at)), from, to, zone)))
    }

    // ── feedSources ──

    @Test fun `with one calendar (or none) nothing - the screen stays as it was`() {
        assertTrue(Appointments.sources(emptyList()).isEmpty())
        assertTrue(Appointments.sources(null).isEmpty())
        assertTrue(Appointments.sources(listOf(CalendarFeed("a", "Werk"))).isEmpty())
    }

    @Test fun `with two or more a colour per calendar in order, and the name (empty when there is none)`() {
        val m = Appointments.sources(listOf(CalendarFeed("a", " Werk "), CalendarFeed("b", ""), CalendarFeed("c", "Sam")))
        assertEquals(listOf(CalendarSource("a", "Werk", 0), CalendarSource("b", "", 1), CalendarSource("c", "Sam", 2)), m.values.toList())
    }

    @Test fun `a colour someone picked goes before the automatic one, an invalid one does not count (Q-56)`() {
        val m = Appointments.sources(listOf(CalendarFeed("a", "Werk", colorNumber = 5.0), CalendarFeed("b", ""), CalendarFeed("c", "Sam", colorNumber = 99.0), CalendarFeed("d", colorNumber = 1.5)))
        assertEquals(listOf(5, 1, 2, 3), m.values.map { it.number })
    }

    @Test fun `a colour of your own keeps its hex code, an invalid one does not count (Q-70)`() {
        val m = Appointments.sources(listOf(CalendarFeed("a", "Werk", colorText = "#A1B2C3"), CalendarFeed("b", "", colorText = "#xyz"), CalendarFeed("c", "Sam", colorNumber = 6.0)))
        assertEquals(listOf<Pair<Int?, String?>>(null to "#a1b2c3", 1 to null, 6 to null), m.values.map { it.number to it.hex })
    }

    @Test fun `after the last colour the colours start again`() {
        val feeds = List(Appointments.SOURCE_COLORS + 2) { CalendarFeed("f$it", "Agenda $it") }
        val m = Appointments.sources(feeds)
        assertEquals(0, m.getValue("f${Appointments.SOURCE_COLORS}").number)
        assertEquals(1, m.getValue("f${Appointments.SOURCE_COLORS + 1}").number)
    }

    // ── take (public/agenda.js) ──

    @Test fun `without a linked calendar there are no appointments at all`() {
        assertNull(Appointments.take(emptyList(), listOf(trip), emptyList()))
        assertEquals(emptyList<Appointment>(), Appointments.take(listOf(CalendarFeed("f")), emptyList(), emptyList()))
    }

    @Test fun `a title marked in Tick does not count as busy and can be put back`() {
        val got = Appointments.take(listOf(CalendarFeed("f")), listOf(trip, trip.copy(title = "Tandarts"), trip.copy(title = "")), listOf("Weekend weg", ""))!!
        assertEquals(listOf(true, false, false), got.map { it.free })
        assertEquals(listOf(true, false, false), got.map { it.marked })
        assertEquals(listOf(BusyChoice.UNMARK, BusyChoice.MARK, null), got.map(Appointments::choice))
    }

    @Test fun `what the calendar itself calls free stays free, without a mark of Tick`() {
        val got = Appointments.take(listOf(CalendarFeed("f")), listOf(trip.copy(free = true)), emptyList())!!.single()
        assertTrue(got.free)
        assertFalse(got.marked)
        assertEquals(BusyChoice.INFO, Appointments.choice(got))
    }

    @Test fun `an informational calendar never makes busy, also when the server does not say so yet (Q-61)`() {
        val feeds = listOf(CalendarFeed("f"), CalendarFeed("school", "School", info = true))
        val got = Appointments.take(feeds, listOf(trip, trip.copy(feed = "school"), trip.copy(feed = "f", info = true)), listOf("Weekend weg"))!!
        assertEquals(listOf(false, true, true), got.map { it.info })
        assertEquals(listOf(true, true, true), got.map { it.free })
        // Marked in Tick only counts for a calendar that makes busy.
        assertEquals(listOf(true, false, false), got.map { it.marked })
    }

    // ── een zone waar de klok om middernacht verspringt (Q-100): 28 maart 2027 begint op de Azoren om 01:00 (= 01:00Z) ──

    private val azores = ZoneId.of("Atlantic/Azores")
    private fun march(events: List<Appointment>) = Appointments.byDay(events, WallClock.startOfDay(LocalDate.of(2027, 3, 1), azores), WallClock.startOfDay(LocalDate.of(2027, 4, 1), azores), azores)

    @Test fun `an appointment over a midnight that does not exist stands on exactly two days`() {
        val got = march(listOf(ev(Instant.parse("2027-03-27T23:00:00Z"), Instant.parse("2027-03-28T02:00:00Z"))))
        assertEquals(listOf("2027-03-27" to 1, "2027-03-28" to 1), got.map { it.key.toString() to it.value.size })
    }

    @Test fun `an appointment at 23 00 the evening before stands on its own day only`() {
        assertEquals(listOf("2027-03-27"), days(march(listOf(ev(Instant.parse("2027-03-28T00:00:00Z"), Instant.parse("2027-03-28T00:30:00Z"))))))
    }
}
