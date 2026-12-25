package nl.detussenpartij.tick.core.pickers

import nl.detussenpartij.tick.logic.WeekStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** A day and a time together: where the picker starts, what Done gives (UTC), and the nights the clock changes. */
class WhenPickerStateTest {
    private val nine = LocalTime.of(9, 0)

    private fun state(current: Instant? = null, now: Instant = NOW, zone: ZoneId = AMSTERDAM) = WhenPickerState.of(current, now, zone, WeekStart.MON, nine)

    @Test fun `without a moment it starts today at the next whole hour`() {
        val state = state()
        assertEquals(LocalDateTime.of(2030, 1, 9, 12, 0), state.wall)
        assertFalse(state.hadValue)
        assertFalse(state.timeOpen)
        assertEquals(Instant.parse("2030-01-09T11:00:00Z"), state.done())
    }

    @Test fun `from eleven at night it starts tomorrow at the default time`() {
        val late = state(now = Instant.parse("2030-01-09T22:30:00Z")) // 23:30 in Amsterdam
        assertEquals(LocalDateTime.of(2030, 1, 10, 9, 0), late.wall)
        // On the last evening of the year that is next year.
        val newYear = state(now = Instant.parse("2030-12-31T22:05:00Z"))
        assertEquals(LocalDateTime.of(2031, 1, 1, 9, 0), newYear.wall)
        assertEquals(LocalDate.of(2030, 12, 31), newYear.date.today)
    }

    @Test fun `a moment there is shows on the wall clock of Tick's zone`() {
        val state = state(current = Instant.parse("2030-07-01T06:45:00Z"))
        assertTrue(state.hadValue)
        assertEquals(LocalDateTime.of(2030, 7, 1, 8, 45), state.wall) // summer time: two hours on
        assertEquals(Instant.parse("2030-07-01T06:45:00Z"), state.done())
        // The same moment in another zone is another day and time, and comes back the same.
        val tokyo = state(current = Instant.parse("2030-07-01T16:45:00Z"), zone = ZoneId.of("Asia/Tokyo"))
        assertEquals(LocalDateTime.of(2030, 7, 2, 1, 45), tokyo.wall)
        assertEquals(Instant.parse("2030-07-01T16:45:00Z"), tokyo.done())
    }

    @Test fun `picking a day and a time gives that moment in UTC`() {
        val state = state()
        state.date.pick(LocalDate.of(2030, 2, 14))
        state.time.pickHour(18)
        state.time.pickMinute(30)
        assertEquals(Instant.parse("2030-02-14T17:30:00Z"), state.done())
        state.date.pick(LocalDate.of(2030, 8, 14))
        assertEquals(Instant.parse("2030-08-14T16:30:00Z"), state.done())
    }

    @Test fun `on the day the clock goes forward a skipped time moves up`() {
        val state = state()
        state.date.pick(LocalDate.of(2030, 3, 31))
        state.time.pickHour(2)
        state.time.pickMinute(30)
        // 02:30 does not exist that night: it is 03:30 summer time.
        assertEquals(Instant.parse("2030-03-31T01:30:00Z"), state.done())
        state.time.pickHour(1)
        assertEquals(Instant.parse("2030-03-31T00:30:00Z"), state.done())
        state.time.pickHour(3)
        assertEquals(Instant.parse("2030-03-31T01:30:00Z"), state.done())
        state.time.pickHour(12)
        state.time.pickMinute(0)
        assertEquals(Instant.parse("2030-03-31T10:00:00Z"), state.done())
    }

    @Test fun `on the day the clock goes back a time that comes twice is the first`() {
        val state = state()
        state.date.pick(LocalDate.of(2030, 10, 27))
        state.time.pickHour(2)
        state.time.pickMinute(30)
        assertEquals(Instant.parse("2030-10-27T00:30:00Z"), state.done())
        state.time.pickHour(3)
        assertEquals(Instant.parse("2030-10-27T02:30:00Z"), state.done())
        // A moment in the second 02:30 shows as 02:30.
        assertEquals(LocalDateTime.of(2030, 10, 27, 2, 30), state(current = Instant.parse("2030-10-27T01:30:00Z")).wall)
    }

    @Test fun `Today with a time that has passed takes the next whole hour`() {
        val state = state()
        state.time.pickHour(9)
        state.time.pickMinute(0)
        state.date.pick(state.date.quick.today)
        state.pickedQuickDay(state.date.quick.today)
        assertEquals(LocalDateTime.of(2030, 1, 9, 12, 0), state.wall)
        // A time that is still to come stays.
        state.time.pickHour(20)
        state.pickedQuickDay(state.date.quick.today)
        assertEquals(LocalTime.of(20, 0), state.time.time)
        // Tomorrow keeps any time.
        state.time.pickHour(7)
        state.date.pick(state.date.quick.tomorrow)
        state.pickedQuickDay(state.date.quick.tomorrow)
        assertEquals(LocalDateTime.of(2030, 1, 10, 7, 0), state.wall)
    }

    @Test fun `late at night Today keeps the time, as there is no whole hour left`() {
        val late = state(current = Instant.parse("2030-01-09T08:00:00Z"), now = Instant.parse("2030-01-09T22:30:00Z"))
        late.pickedQuickDay(late.date.quick.today)
        assertEquals(LocalTime.of(9, 0), late.time.time)
    }

    @Test fun `the quick times set the time`() {
        val state = state()
        assertEquals(listOf(LocalTime.of(9, 0), LocalTime.of(13, 0), LocalTime.of(19, 0)), state.quickTimes)
        state.openTime(true)
        state.time.toggleType()
        state.pickQuickTime(LocalTime.of(19, 0))
        assertEquals(LocalTime.of(19, 0), state.time.time)
        assertEquals(TimeTab.HOUR, state.time.tab)
    }

    @Test fun `a typed time is taken over on the way back to the calendar and on Done`() {
        val state = state()
        assertTrue(state.toggleTime())
        assertTrue(state.timeOpen)
        state.time.toggleType()
        state.time.type("715")
        assertTrue(state.toggleTime())
        assertFalse(state.timeOpen)
        assertEquals(LocalTime.of(7, 15), state.time.time)

        state.openTime(true)
        state.time.toggleType()
        state.time.type("2130")
        assertEquals(Instant.parse("2030-01-09T20:30:00Z"), state.done())
    }

    @Test fun `a typed time that is not one keeps the picker open`() {
        val state = state()
        state.openTime(true)
        state.time.toggleType()
        state.time.type("25:00")
        assertFalse(state.openTime(false))
        assertTrue(state.timeOpen)
        assertTrue(state.time.invalid)
        // Done from the calendar with the same field: back to the grid, nothing picked.
        assertNull(state.done())
        assertTrue(state.timeOpen)
        state.time.type("8")
        assertEquals(Instant.parse("2030-01-09T07:00:00Z"), state.done())
    }

    @Test fun `what was picked survives a rotation`() {
        val current = Instant.parse("2030-05-05T10:00:00Z")
        val state = state(current)
        state.date.pick(LocalDate.of(2030, 12, 31))
        state.date.shiftMonth(1)
        state.openTime(true)
        state.time.pickHour(22)
        val back = WhenPickerState.saver(current, NOW, AMSTERDAM, WeekStart.MON, nine).roundTrip(state)
        assertEquals(LocalDateTime.of(2030, 12, 31, 22, 0), back.wall)
        assertEquals(state.date.month, back.date.month)
        assertTrue(back.timeOpen)
        assertEquals(TimeTab.MINUTE, back.time.tab)
        assertTrue(back.hadValue)
        assertEquals(Instant.parse("2030-12-31T21:00:00Z"), back.done())
    }
}
