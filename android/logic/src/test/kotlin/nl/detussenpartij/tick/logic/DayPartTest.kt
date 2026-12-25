package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Test

/** [Appointments.part]: what an appointment takes of one day (here the day from 1000 to 2000). */
class DayPartTest {
    private fun part(start: Long, end: Long) = Appointments.part(start, end, 1000, 2000)

    @Test fun `an appointment of one day has its own times`() {
        assertEquals(DayPart.BETWEEN, part(1400, 1500))
        assertEquals("from midnight", DayPart.BETWEEN, part(1000, 1500))
        assertEquals("until midnight", DayPart.BETWEEN, part(1400, 2000))
        assertEquals("without length", DayPart.BETWEEN, part(1400, 1400))
    }

    @Test fun `one of several days starts, goes on and ends`() {
        assertEquals(DayPart.FROM, part(1400, 5100))
        assertEquals(DayPart.ALL_DAY, part(400, 5100))
        assertEquals(DayPart.UNTIL, part(400, 1100))
        assertEquals("until the last midnight: the whole last day", DayPart.ALL_DAY, part(400, 2000))
        assertEquals("from midnight to midnight", DayPart.ALL_DAY, part(1000, 2000))
    }
}
