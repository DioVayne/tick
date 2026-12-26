package nl.detussenpartij.tick

import nl.detussenpartij.tick.core.calendar.CalendarState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How many calendars the start screen of Settings says are linked: never a guess. */
class CalendarLineTest {
    @Test fun `what the server said counts, before that what is ticked on this phone, and else nothing is said`() {
        assertNull("still reading", linkedCalendars(null, 2))
        assertNull("the server never said, nothing is ticked", linkedCalendars(CalendarState(), 0))
        assertEquals(2, linkedCalendars(CalendarState(), 2))
        assertEquals("the server knows the other ones too", 3, linkedCalendars(CalendarState(loaded = true, calendars = 3), 1))
        assertEquals("unlinked elsewhere", 0, linkedCalendars(CalendarState(loaded = true, calendars = 0), 1))
    }
}
