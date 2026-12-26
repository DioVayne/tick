package nl.detussenpartij.tick.core.pickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/** Dates and times as the pickers write them, in English and Dutch. */
class PickerFormatsTest {
    private val en = PickerFormats("en")
    private val nl = PickerFormats("nl")
    private val day = LocalDate.of(2030, 1, 9)

    @Test fun `the month above the grid`() {
        assertEquals("January 2030", en.month(YearMonth.of(2030, 1)))
        assertEquals("Januari 2030", nl.month(YearMonth.of(2030, 1)))
    }

    @Test fun `the weekdays above the grid have no full stop`() {
        assertEquals("Mon", en.weekday(DayOfWeek.MONDAY))
        assertEquals("ma", nl.weekday(DayOfWeek.MONDAY))
        assertEquals("zo", nl.weekday(DayOfWeek.SUNDAY))
    }

    @Test fun `a day for a screen reader, in the summary and as an end date`() {
        assertEquals("Wednesday 9 January 2030", en.day(day))
        assertEquals("woensdag 9 januari 2030", nl.day(day))
        assertEquals("Wed, 9 Jan", en.summary(day))
        assertEquals("wo 9 jan", nl.summary(day))
        assertEquals("9 Jan 2030", en.date(day))
        assertEquals("31 dec 2030", nl.date(LocalDate.of(2030, 12, 31)))
    }

    @Test fun `times have 24 hours`() {
        assertEquals("09:05", en.time(LocalTime.of(9, 5)))
        assertEquals("19:00", nl.time(LocalTime.of(19, 0)))
    }

    @Test fun `any other language reads like English`() {
        assertEquals(en, PickerFormats("de"))
        assertNotEquals(en, nl)
        assertEquals("January 2030", PickerFormats("fr").month(YearMonth.of(2030, 1)))
    }
}
