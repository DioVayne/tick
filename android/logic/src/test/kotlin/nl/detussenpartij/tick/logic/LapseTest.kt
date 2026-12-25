package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** The Kotlin side of [Lapse]: zone and reset are passed in. The moments themselves are in LapseGoldenTest. */
class LapseTest {
    private val ams = ZoneId.of("Europe/Amsterdam")
    private val at = Instant::parse

    @Test fun `an evening lapses the next morning at 04 00`() {
        assertEquals(LocalTime.of(4, 0), Lapse.DEFAULT_RESET)
        assertEquals(at("2026-12-02T03:00:00Z"), Lapse.lapseAt(at("2026-12-01T17:00:00Z"), ams)) // 18:00
        assertEquals(at("2026-12-02T03:00:00Z"), Lapse.lapseAt(at("2026-12-01T23:00:00Z"), ams)) // midnight: exactly four hours
        assertEquals(at("2026-12-03T03:00:00Z"), Lapse.lapseAt(at("2026-12-02T01:00:00Z"), ams)) // 02:00: the morning after
    }

    @Test fun `the reset and the zone are arguments`() {
        assertEquals(at("2026-12-02T06:30:00Z"), Lapse.lapseAt(at("2026-12-01T17:00:00Z"), ams, LocalTime.of(7, 30)))
        assertEquals(at("2026-12-02T09:00:00Z"), Lapse.lapseAt(at("2026-12-01T23:00:00Z"), ZoneId.of("America/New_York")))
        // Only the hour and the minute of the reset count.
        assertEquals(at("2026-12-02T06:30:00Z"), Lapse.lapseAt(at("2026-12-01T17:00:00Z"), ams, LocalTime.of(7, 30, 59, 999)))
    }

    @Test fun `a setting that is not a time is the default`() {
        assertEquals(LocalTime.of(5, 30), Lapse.resetTime("05:30"))
        for (bad in listOf(null, "", "5:30", "24:00", "x")) {
            assertFalse(Lapse.validReset(bad))
            assertEquals(Lapse.DEFAULT_RESET, Lapse.resetTime(bad))
        }
        assertTrue(Lapse.validReset(Lapse.DAY_RESET))
    }

    @Test fun `an occurrence is open exactly until it lapses`() {
        // At 10:00 on the 4th the last reset was 04:00 that day: what fell at or before midnight has lapsed.
        val now = at("2026-12-04T09:00:00Z")
        val edge = Lapse.openAfter(now, ams)
        assertEquals(at("2026-12-03T23:00:00Z"), edge)
        assertFalse(Lapse.lapseAt(edge, ams).isAfter(now))
        assertTrue(Lapse.lapseAt(edge.plusMillis(1), ams).isAfter(now))
    }
}
