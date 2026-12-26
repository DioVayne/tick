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

    // ---------- zones where the clock jumps at midnight (test/calendar.test.ts, Q-100) ----------

    private fun start(zone: String, y: Int, m: Int, d: Int) = WallClock.startOfDay(LocalDate.of(y, m, d), ZoneId.of(zone))

    @Test fun `a day without midnight starts at 01 00, not at 23 00 the evening before`() {
        assertEquals(Instant.parse("2027-03-28T01:00:00Z"), start("Atlantic/Azores", 2027, 3, 28))
        for ((zone, day) in listOf(
            "Atlantic/Azores" to LocalDate.of(2027, 3, 28), "America/Santiago" to LocalDate.of(2026, 9, 6),
            "America/Havana" to LocalDate.of(2025, 3, 9), "Africa/Cairo" to LocalDate.of(2025, 4, 25),
        )) {
            val at = WallClock.startOfDay(day, ZoneId.of(zone))
            assertEquals(zone, day.atTime(1, 0), WallClock.parts(at, ZoneId.of(zone)))
            assertEquals(zone, day.minusDays(1), WallClock.parts(at.minusMillis(1), ZoneId.of(zone)).toLocalDate())
        }
    }

    @Test fun `with midnight twice the day starts at the first`() {
        // 31 October 2027: 01:00 becomes 00:00.
        assertEquals(Instant.parse("2027-10-31T00:00:00Z"), start("Atlantic/Azores", 2027, 10, 31))
        assertEquals(LocalDate.of(2027, 10, 30), WallClock.parts(Instant.parse("2027-10-30T23:59:59Z"), ZoneId.of("Atlantic/Azores")).toLocalDate())
    }

    /** java.time's own start of a day is the same rule (the widget and driving mode use it). */
    @Test fun `in every zone the start of a day is the one java-time gives, around every change of the clock`() {
        for (id in ZoneId.getAvailableZoneIds()) {
            val zone = ZoneId.of(id)
            for (change in zone.rules.getTransitions(from = 2015, to = 2032)) for (n in -1L..1L) {
                val day = change.dateTimeBefore.toLocalDate().plusDays(n)
                assertEquals("$id $day", day.atStartOfDay(zone).toInstant(), WallClock.startOfDay(day, zone))
            }
        }
    }

    private fun java.time.zone.ZoneRules.getTransitions(from: Int, to: Int): List<java.time.zone.ZoneOffsetTransition> {
        val end = Instant.parse("$to-01-01T00:00:00Z")
        return generateSequence(nextTransition(Instant.parse("$from-01-01T00:00:00Z"))) { nextTransition(it.instant) }.takeWhile { it.instant < end }.toList()
    }

    /** The case of the same name in golden/today.json, with the new answer. */
    @Test fun `Today in Havana, on the day without midnight`() {
        class Task(override val id: String, at: String) : TodayTask {
            override val remindAt: Instant = Instant.parse(at)
            override val done = false
            override val isSubtask = false
            override val deleted = false
            override val condWait = false
        }
        val tasks = listOf(
            Task("22:59 yesterday", "2025-03-09T03:59:59Z"), Task("23:00 yesterday", "2025-03-09T04:00:00Z"), Task("01:00 summer time", "2025-03-09T05:00:00Z"),
            Task("23:59 today", "2025-03-10T03:59:59Z"), Task("00:00 tomorrow", "2025-03-10T04:00:00Z"),
        )
        val got = Today.sections(tasks, emptySet(), Instant.parse("2025-03-09T15:00:00Z"), ZoneId.of("America/Havana"))
        assertEquals(listOf("22:59 yesterday", "23:00 yesterday"), got.late.map { it.id })
        assertEquals(listOf("01:00 summer time", "23:59 today"), got.today.map { it.id })
        assertEquals(Instant.parse("2025-03-09T05:00:00Z"), got.dayStart)
    }
}
