package nl.detussenpartij.tick.core.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** [AddOnDay]: the day goes to the sheet for a new task as text and comes back as a day. */
class AddOnDayTest {
    @Test fun `a day goes there and back`() {
        val day = LocalDate.of(2030, 1, 12)
        assertEquals("2030-01-12", AddOnDay.arg(day))
        assertEquals(day, AddOnDay.day(AddOnDay.arg(day)))
    }

    @Test fun `what is not a day is no day`() {
        for (bad in listOf(null, "", "today", "list:Home", "2030-13-40")) assertNull(bad, AddOnDay.day(bad))
    }
}
