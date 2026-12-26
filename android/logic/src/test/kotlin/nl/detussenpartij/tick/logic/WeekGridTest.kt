package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** [WeekGrid] where it is not the JavaScript: the day the clock changes, and what one day says of a long appointment. */
class WeekGridTest {
    private val ams = ZoneId.of("Europe/Amsterdam")
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()
    private fun ev(from: String, to: String, title: String = "Dentist") = Appointment("a", title, Instant.parse(from), Instant.parse(to))
    private val back = LocalDate.of(2026, 10, 25) // 03:00 becomes 02:00
    private val forward = LocalDate.of(2026, 3, 29) // 02:00 becomes 03:00

    @Test fun `the hour that comes twice is the first one, as the time that is then set`() {
        val at = WeekGrid.slotAt(back, 4, ams)
        assertEquals("2026-10-25T00:00:00Z", Instant.ofEpochMilli(at).toString())
        val slots = WeekGrid.slots(WeekGrid.day(back, ams), null, emptyList(), emptySet(), ams)
        assertEquals(WeekGrid.SLOTS, slots.size)
        // A reminder set at 02:30 is found back at 02:30.
        assertEquals(5, slots.indexOfFirst { it.at == ms("2026-10-25T00:30:00Z") })
        // During the second 02:15 the rows of both hours are gone by; 03:00 is still to come.
        val now = ms("2026-10-25T01:15:00Z")
        assertTrue(slots[5].past(now))
        assertFalse(slots[6].past(now))
    }

    @Test fun `an appointment and now stand at their time on the clock on the day it changes`() {
        for ((date, from, to) in listOf(Triple(back, "2026-10-25T13:00:00Z", "2026-10-25T14:00:00Z"), Triple(forward, "2026-03-29T12:00:00Z", "2026-03-29T13:00:00Z"))) {
            val day = WeekGrid.day(date, ams)
            val e = WeekGrid.events(day, listOf(ev(from, to)), ams).single()
            assertEquals("$date at 14:00", 28.0, e.top, 0.0)
            assertEquals(2.0, e.len, 0.0)
            assertEquals(28.0, WeekGrid.rowOf(ms(from), day, ams), 0.0)
            val slot = WeekGrid.slots(day, listOf(ev(from, to)), emptyList(), emptySet(), ams)
            assertEquals(listOf(28, 29), slot.filter { it.busy != null }.map { it.row })
        }
    }

    @Test fun `an appointment of several days says on each day what is true there`() {
        val long = ev("2026-01-12T13:00:00Z", "2026-01-14T10:00:00Z", "Workshop")
        val parts = (12..14).map { WeekGrid.events(WeekGrid.day(LocalDate.of(2026, 1, it), ams), listOf(long), ams).single() }
        assertEquals(listOf(DayPart.FROM, DayPart.ALL_DAY, DayPart.UNTIL), parts.map { it.part })
        assertEquals(listOf(28.0 to 20.0, 0.0 to 48.0, 0.0 to 22.0), parts.map { it.top to it.len })
    }

    @Test fun `an appointment that ends at midnight is not on the next day`() {
        val late = ev("2026-01-12T22:00:00Z", "2026-01-12T23:00:00Z")
        assertEquals(1, WeekGrid.events(WeekGrid.day(LocalDate.of(2026, 1, 12), ams), listOf(late), ams).size)
        assertEquals(0, WeekGrid.events(WeekGrid.day(LocalDate.of(2026, 1, 13), ams), listOf(late), ams).size)
    }

    @Test fun `a day without a midnight has all its half hours`() {
        // Cuba: the clock goes from 00:00 to 01:00.
        val zone = ZoneId.of("America/Havana")
        val day = WeekGrid.day(LocalDate.of(2024, 3, 10), zone)
        val slots = WeekGrid.slots(day, null, emptyList(), emptySet(), zone)
        assertEquals(WeekGrid.SLOTS, slots.size)
        assertTrue(slots.zipWithNext().all { (a, b) -> a.time < b.time })
        assertTrue(slots.all { it.at >= day.start && it.at < day.end })
    }
}
