package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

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

    @Test fun `the day starts at midnight on the wall clock`() {
        assertEquals(Instant.parse("2026-10-20T22:00:00Z"), WallClock.startOfDay(LocalDate.of(2026, 10, 21), ams))
        assertEquals(Instant.parse("2026-10-21T00:00:00Z"), WallClock.startOfDay(LocalDate.of(2026, 10, 21), ZoneId.of("UTC")))
    }
}
