package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** The Kotlin side of [QuickDate]: the moment and the settings are arguments. What is found is in QuickDateGoldenTest. */
class QuickDateTest {
    private val ams = ZoneId.of("Europe/Amsterdam")
    private val now = Instant.parse("2026-11-18T09:30:00Z") // Wednesday 18 November 2026, 10:30 in Amsterdam

    @Test fun `a date and a time leave the rest as the title`() {
        assertEquals(QuickDate.Found("2026-11-19T15:00", "tandarts bellen", "morgen 15:00"), QuickDate.find("tandarts bellen morgen 15:00", now, ams))
        assertNull(QuickDate.find("goedemorgen zeggen", now, ams))
    }

    @Test fun `the zone decides what today is`() {
        assertEquals("2026-11-19T09:00", QuickDate.find("morgen", now, ams)?.value)
        // At 23:30 UTC it is already Thursday in Amsterdam and still Wednesday in New York.
        val late = Instant.parse("2026-11-18T23:30:00Z")
        assertEquals("2026-11-20T09:00", QuickDate.find("morgen", late, ams)?.value)
        assertEquals("2026-11-19T09:00", QuickDate.find("morgen", late, ZoneId.of("America/New_York"))?.value)
    }

    @Test fun `next week starts on the day that is set, Monday unless given`() {
        assertEquals("2026-11-23T09:00", QuickDate.find("volgende week", now, ams)?.value)
        assertEquals("2026-11-22T09:00", QuickDate.find("volgende week", now, ams, WeekStart.SUN)?.value)
    }

    @Test fun `a date without a time takes the default time, 09 00 unless given`() {
        assertEquals("2026-11-20T09:00", QuickDate.find("vrijdag", now, ams)?.value)
        assertEquals("2026-11-20T07:30", QuickDate.find("vrijdag", now, ams, defaultTime = LocalTime.of(7, 30))?.value)
        // Only the hour and the minute count.
        assertEquals("2026-11-20T07:30", QuickDate.find("vrijdag", now, ams, defaultTime = LocalTime.of(7, 30, 59))?.value)
    }

    @Test fun `the value as a moment`() {
        val found = checkNotNull(QuickDate.find("over 2 uur oven uit", now, ams))
        assertEquals(Instant.parse("2026-11-18T11:30:00Z"), found.instant(ams))
        assertEquals(Instant.parse("2026-11-18T17:30:00Z"), found.instant(ZoneId.of("America/New_York")))
        // A year that is not four digits is written as it is; no date field reads that.
        val odd = checkNotNull(QuickDate.find("1-1-0099", now, ams))
        assertEquals("99-01-01T09:00", odd.value)
        assertNull(odd.instant(ams))
    }

    /** test/quickdate.test.ts, Q-100. */
    @Test fun `half 1 is 12 30, not half past midnight`() {
        assertEquals(QuickDate.Found("2026-11-19T12:30", "lunch", "morgen half 1"), QuickDate.find("lunch morgen half 1", now, ams))
        assertEquals("2026-11-18T12:30", QuickDate.find("lunch om half 1", now, ams)?.value)
        assertEquals("2026-11-19T13:30", QuickDate.find("lunch morgen half 2", now, ams)?.value)
        assertEquals("2026-11-19T12:30", QuickDate.find("lunch morgen half 13", now, ams)?.value)
        assertEquals("half 0 is no time", "2026-11-19T09:00", QuickDate.find("lunch morgen half 0", now, ams)?.value)
        assertNull(QuickDate.find("lunch om half 0", now, ams))
    }
}
