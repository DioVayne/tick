package nl.detussenpartij.tick.core.pickers

import nl.detussenpartij.tick.logic.WeekStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The date picker's state: what is picked, which month shows, the quick days and the grid of `logic.TaskCalendar`. */
class DatePickerStateTest {
    private val today = LocalDate.of(2030, 1, 9)

    @Test fun `opens on the month of today, or of the picked day`() {
        assertEquals(YearMonth.of(2030, 1), DatePickerState(today, WeekStart.MON).month)
        val picked = DatePickerState(today, WeekStart.MON, LocalDate.of(2030, 6, 3))
        assertEquals(YearMonth.of(2030, 6), picked.month)
        assertEquals(LocalDate.of(2030, 6, 3), picked.selected)
        assertNull(DatePickerState(today, WeekStart.MON).selected)
    }

    @Test fun `picking a day selects it and shows its month`() {
        val state = DatePickerState(today, WeekStart.MON)
        assertTrue(state.pick(LocalDate.of(2030, 1, 20)))
        assertEquals(LocalDate.of(2030, 1, 20), state.selected)
        // A grey day of the next month at the end of the grid: the month follows.
        assertTrue(state.pick(LocalDate.of(2030, 2, 2)))
        assertEquals(YearMonth.of(2030, 2), state.month)
        // A day that has passed can be picked too, as in the web app.
        assertTrue(state.pick(LocalDate.of(2029, 12, 31)))
        assertEquals(YearMonth.of(2029, 12), state.month)
    }

    @Test fun `clearing takes the day away and leaves the month`() {
        val state = DatePickerState(today, WeekStart.MON, LocalDate.of(2030, 3, 5))
        state.clear()
        assertNull(state.selected)
        assertEquals(YearMonth.of(2030, 3), state.month)
    }

    @Test fun `the month goes over the end of the year, both ways`() {
        val state = DatePickerState(today, WeekStart.MON, LocalDate.of(2030, 12, 15))
        state.shiftMonth(1)
        assertEquals(YearMonth.of(2031, 1), state.month)
        state.shiftMonth(-1)
        state.shiftMonth(-12)
        assertEquals(YearMonth.of(2029, 12), state.month)
        state.shiftMonth(-1)
        state.shiftMonth(2)
        assertEquals(YearMonth.of(2030, 1), state.month)
        state.showMonth(YearMonth.of(2032, 2))
        assertEquals(YearMonth.of(2032, 2), state.month)
        // Looking at another month does not pick anything.
        assertEquals(LocalDate.of(2030, 12, 15), state.selected)
    }

    @Test fun `the grid starts on the first day of the week`() {
        val monday = DatePickerState(today, WeekStart.MON)
        assertEquals(DayOfWeek.MONDAY, monday.weekdays.first())
        assertEquals(LocalDate.of(2029, 12, 31), monday.grid().first().first().day)
        assertFalse(monday.grid().first().first().inMonth)
        assertEquals(5, monday.grid().size)
        val sunday = DatePickerState(today, WeekStart.SUN)
        assertEquals(DayOfWeek.SUNDAY, sunday.weekdays.first())
        assertEquals(LocalDate.of(2029, 12, 30), sunday.grid().first().first().day)
        // A month can need six weeks (March 2030 starts on a Friday, with Sunday first) or four (February 2026, Sunday first).
        assertEquals(6, sunday.grid(YearMonth.of(2030, 3)).size)
        assertEquals(4, sunday.grid(YearMonth.of(2026, 2)).size)
        assertTrue(monday.grid().all { week -> week.size == 7 })
    }

    @Test fun `the quick days are today, tomorrow and the first day of next week`() {
        val monday = DatePickerState(today, WeekStart.MON).quick
        assertEquals(listOf(today, LocalDate.of(2030, 1, 10), LocalDate.of(2030, 1, 14)), listOf(monday.today, monday.tomorrow, monday.nextWeek))
        assertEquals(LocalDate.of(2030, 1, 13), DatePickerState(today, WeekStart.SUN).quick.nextWeek)
        // On the first day of the week, next week is a whole week on.
        assertEquals(LocalDate.of(2030, 1, 21), DatePickerState(LocalDate.of(2030, 1, 14), WeekStart.MON).quick.nextWeek)
        // Over the end of the year.
        assertEquals(LocalDate.of(2031, 1, 1), DatePickerState(LocalDate.of(2030, 12, 31), WeekStart.MON).quick.tomorrow)
    }

    @Test fun `a day before the first day allowed cannot be picked`() {
        val min = LocalDate.of(2030, 1, 9)
        val state = DatePickerState(today, WeekStart.MON, min = min)
        assertFalse(state.canPick(LocalDate.of(2030, 1, 8)))
        assertFalse(state.pick(LocalDate.of(2030, 1, 8)))
        assertNull(state.selected)
        assertTrue(state.pick(min))
        assertEquals(min, state.selected)
    }

    @Test fun `today is the day in Tick's time zone, also in the night of a clock change`() {
        // 30 March 2030, 23:30 UTC is already 31 March in Amsterdam (the night the clock goes forward).
        assertEquals(LocalDate.of(2030, 3, 31), DatePickerState.today(Instant.parse("2030-03-30T23:30:00Z"), AMSTERDAM))
        // 27 October 2030, 22:30 UTC: the clock went back that night, so it is 23:30 and still the 27th.
        assertEquals(LocalDate.of(2030, 10, 27), DatePickerState.today(Instant.parse("2030-10-27T22:30:00Z"), AMSTERDAM))
        assertEquals(LocalDate.of(2030, 10, 28), DatePickerState.today(Instant.parse("2030-10-27T23:00:00Z"), AMSTERDAM))
        // The phone's zone plays no part: in Auckland it is a day later already.
        assertEquals(LocalDate.of(2030, 1, 10), DatePickerState.today(NOW.plusSeconds(4 * 3600), ZoneId.of("Pacific/Auckland")))
    }

    @Test fun `what was picked survives a rotation`() {
        val state = DatePickerState(today, WeekStart.SUN, LocalDate.of(2030, 12, 31), min = LocalDate.of(2030, 1, 1))
        state.shiftMonth(1)
        val back = DatePickerState.saver(today, WeekStart.SUN, LocalDate.of(2030, 1, 1)).roundTrip(state)
        assertEquals(LocalDate.of(2030, 12, 31), back.selected)
        assertEquals(YearMonth.of(2031, 1), back.month)
        assertEquals(WeekStart.SUN, back.weekStart)
        assertFalse(back.canPick(LocalDate.of(2029, 12, 31)))
        // Nothing picked survives as nothing picked.
        assertNull(DatePickerState.saver(today, WeekStart.MON).roundTrip(DatePickerState(today, WeekStart.MON)).selected)
    }

    @Test fun `months are numbered so that a pager can count them`() {
        val months = listOf(YearMonth.of(2029, 12), YearMonth.of(2030, 1), YearMonth.of(2030, 12), YearMonth.of(1, 1))
        for (month in months) assertEquals(month, DatePickerState.monthOf(DatePickerState.monthIndex(month)))
        assertEquals(1L, DatePickerState.monthIndex(YearMonth.of(2030, 1)) - DatePickerState.monthIndex(YearMonth.of(2029, 12)))
    }
}
