package nl.detussenpartij.tick.core.data

import nl.detussenpartij.tick.logic.WeekStart
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

/** The two settings a date needs, read from the stored `/config.js` as the web app reads them. */
class DayPrefsTest {
    @Test fun `the week start and the time of a reminder without a time come from the server's settings`() {
        assertEquals(DayPrefs(WeekStart.of("sun"), LocalTime.of(7, 30)), DayPrefs.of("""{"timeZone":"Europe/Amsterdam","weekStart":"sun","reminderTime":"07:30"}"""))
    }

    @Test fun `what is missing or unreadable gets the default, Monday and 09 00`() {
        val default = DayPrefs(WeekStart.MON, LocalTime.of(9, 0))
        assertEquals(default, DayPrefs())
        assertEquals(default, DayPrefs.of(null))
        assertEquals(default, DayPrefs.of(""))
        assertEquals(default, DayPrefs.of("not json {"))
        assertEquals(default, DayPrefs.of("[1,2]"))
        assertEquals(default, DayPrefs.of("""{"timeZone":"Europe/Amsterdam"}"""))
        assertEquals(default, DayPrefs.of("""{"weekStart":"someday","reminderTime":"25:99"}"""))
    }
}
