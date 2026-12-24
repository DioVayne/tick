package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class WallClockTest {
    private val ams = ZoneId.of("Europe/Amsterdam")

    @Test fun `the wall clock at a moment`() {
        assertEquals(LocalDateTime.of(2026, 10, 21, 12, 0), WallClock.parts(Instant.parse("2026-10-21T10:00:00Z"), ams))
        assertEquals(LocalDateTime.of(2026, 1, 1, 0, 30), WallClock.parts(Instant.parse("2025-12-31T23:30:00Z"), ams))
    }

    @Test fun `the moment of a wall-clock time, summer and winter`() {
        assertEquals(Instant.parse("2026-07-01T08:00:00Z"), WallClock.toInstant(LocalDateTime.of(2026, 7, 1, 10, 0), ams))
        assertEquals(Instant.parse("2026-12-01T09:00:00Z"), WallClock.toInstant(LocalDateTime.of(2026, 12, 1, 10, 0, 45), ams))
    }

    @Test fun `a time that exists twice is the second one, like the JavaScript`() {
        // 02:30 on the night the clock goes back: 00:30Z (summer time) and 01:30Z (winter time).
        assertEquals(Instant.parse("2026-10-25T01:30:00Z"), WallClock.toInstant(LocalDateTime.of(2026, 10, 25, 2, 30), ams))
    }

    @Test fun `a picked time that exists twice is the first one, and one in the gap moves up`() {
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), WallClock.pickedToInstant(LocalDateTime.of(2026, 10, 25, 2, 30), ams))
        assertEquals(Instant.parse("2026-03-29T01:30:00Z"), WallClock.pickedToInstant(LocalDateTime.of(2026, 3, 29, 2, 30, 59), ams)) // 03:30
    }

    @Test fun `a date and time field, there and back`() {
        assertEquals("2026-11-09T20:00", WallClock.toWallInput(Instant.parse("2026-11-09T19:00:00Z"), ams))
        assertEquals(Instant.parse("2026-11-09T19:00:00Z"), WallClock.fromWallInput("2026-11-09T20:00", ams))
        assertEquals("", WallClock.toWallInput(null, ams))
        assertNull(WallClock.fromWallInput(null, ams))
        assertNull(WallClock.fromWallInput("9 November", ams))
    }

    @Test fun `the zone of a setting, and UTC when it is not one`() {
        assertEquals(ams, WallClock.zoneOrUtc("Europe/Amsterdam"))
        assertEquals(ams, WallClock.zoneOrUtc("europe/amsterdam"))
        assertEquals(ZoneId.of("America/Los_Angeles"), WallClock.zoneOrUtc("PST"))
        assertEquals(ZoneOffset.ofHoursMinutes(-5, -30), WallClock.zoneOrUtc("-05:30"))
        for (unknown in listOf(null, "", "Europe/Amsterdm", "UTC+2", "Z", "+2", "+24:00")) assertEquals(WallClock.UTC, WallClock.zoneOrUtc(unknown))
        // java.time stops at 18 hours from UTC; JavaScript goes on to 23:59. Nobody lives there.
        assertEquals(ZoneOffset.ofHours(18), WallClock.zoneOrUtc("+18:00"))
        assertEquals(WallClock.UTC, WallClock.zoneOrUtc("+18:01"))
    }

    @Test fun `the day starts at midnight on the wall clock`() {
        assertEquals(Instant.parse("2026-10-20T22:00:00Z"), WallClock.startOfDay(LocalDate.of(2026, 10, 21), ams))
        assertEquals(Instant.parse("2026-10-21T00:00:00Z"), WallClock.startOfDay(LocalDate.of(2026, 10, 21), ZoneId.of("UTC")))
    }
}
