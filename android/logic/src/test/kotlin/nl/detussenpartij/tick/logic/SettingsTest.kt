package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

/** [WeekStart] and [DefaultTime]: settings as text, turned into something to pass on. */
class SettingsTest {
    @Test fun `the week starts on Monday unless the setting says Sunday`() {
        assertEquals(WeekStart.SUN, WeekStart.of("sun"))
        for (other in listOf(null, "", "mon", "Sun", "sat")) assertEquals(WeekStart.MON, WeekStart.of(other))
        assertEquals(DayOfWeek.MONDAY, WeekStart.MON.days.first())
        assertEquals(listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.SATURDAY), WeekStart.SUN.days.let { listOf(it[0], it[1], it[6]) })
        for (start in WeekStart.entries) assertEquals(start, WeekStart.of(start.key))
    }

    @Test fun `the default time is 09 00 unless the setting is a time`() {
        assertEquals(LocalTime.of(7, 30), DefaultTime.parse("07:30"))
        for (other in listOf(null, "", "7:30", "24:00", "07:30:00")) assertEquals(DefaultTime.FALLBACK, DefaultTime.parse(other))
        assertEquals(LocalTime.of(9, 0), DefaultTime.FALLBACK)
    }
}
