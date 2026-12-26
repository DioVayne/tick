package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The Kotlin side of [Repeat]: zone and moments are passed in. What the rules give is in RepeatGoldenTest. */
class RepeatTest {
    private val ams = ZoneId.of("Europe/Amsterdam")
    private val newYork = ZoneId.of("America/New_York")

    /** Sunday 18 October 2026, 10:00 in Amsterdam (summer time); the clock goes back on the 25th. */
    private val sunday = Instant.parse("2026-10-18T08:00:00Z")

    @Test fun `the zone is an argument, not a global`() {
        // 10:00 stays 10:00 in Amsterdam across the change to winter time; in New York that week has no change.
        assertEquals(Instant.parse("2026-10-25T09:00:00Z"), Repeat.nextOccurrence("FREQ=WEEKLY", sunday, sunday, ams))
        assertEquals(Instant.parse("2026-10-25T08:00:00Z"), Repeat.nextOccurrence("FREQ=WEEKLY", sunday, sunday, newYork))
    }

    @Test fun `a rule that is already read gives the same`() {
        val rule = RepeatRule(Freq.WEEKLY, interval = 2, byDay = listOf(ByDay(DayOfWeek.SUNDAY)))
        val late = Instant.parse("2026-10-28T12:00:00Z")
        assertEquals(Instant.parse("2026-11-01T09:00:00Z"), Repeat.nextOccurrence(rule, sunday, late, ams))
        assertEquals(Repeat.nextOccurrence(rule.format(), sunday, late, ams), Repeat.nextOccurrence(rule, sunday, late, ams))
    }

    @Test fun `after the end there is no next time`() {
        assertNull(Repeat.nextOccurrence("FREQ=WEEKLY;BYDAY=SU;UNTIL=20261101", sunday, Instant.parse("2026-11-01T09:00:00Z"), ams))
    }

    @Test fun `after is strict, also within a millisecond`() {
        assertEquals(sunday, Repeat.nextOccurrence("FREQ=DAILY", sunday, sunday.minusNanos(1), ams))
        assertEquals(Instant.parse("2026-10-19T08:00:00Z"), Repeat.nextOccurrence("FREQ=DAILY", sunday, sunday.plusNanos(1), ams))
    }

    @Test fun `errors have their own types`() {
        assertThrows(InvalidRepeatRule::class.java) { Repeat.nextOccurrence("onzin", sunday, sunday, ams) }
        // Only a rule built by hand can step over everything the engine looks at; a text goes to 99 at most.
        val e: IllegalStateException = assertThrows(NoOccurrenceException::class.java) {
            Repeat.nextOccurrence(RepeatRule(Freq.DAILY, interval = 2_000), sunday, sunday, ams)
        }
        assertEquals("no next occurrence found for rule: FREQ=DAILY;INTERVAL=2000", e.message)
    }

    /** test/herhalen.test.ts (Q-96): the week numbers were fractions, which rounded differently past week 2048 and 4096 since 1970. */
    @Test fun `every week also works for a series from before April 2009 or past July 2048`() {
        for ((rule, start, after, next) in listOf(
            listOf("FREQ=WEEKLY", "2009-03-02T09:00:00Z", "2026-12-26T12:00:00Z", "2026-12-28T09:00:00Z"),
            listOf("FREQ=WEEKLY;INTERVAL=2", "2009-03-30T09:00:00Z", "2009-03-31T00:00:00Z", "2009-04-13T09:00:00Z"),
            listOf("FREQ=WEEKLY;BYDAY=TU,SU", "2026-12-22T09:00:00Z", "2048-07-08T00:00:00Z", "2048-07-12T08:00:00Z"),
            listOf("FREQ=WEEKLY;INTERVAL=3", "2026-12-22T09:00:00Z", "2050-01-01T00:00:00Z", "2050-01-11T09:00:00Z"),
        )) assertEquals(rule, Instant.parse(next), Repeat.nextOccurrence(rule, Instant.parse(start), Instant.parse(after), ams))
        // And from before 1970, where the numbers are negative.
        assertEquals(Instant.parse("1969-12-01T09:00:00Z"), Repeat.nextOccurrence("FREQ=WEEKLY;BYDAY=MO", Instant.parse("1969-11-26T09:00:00Z"), Instant.parse("1969-11-26T09:00:00Z"), WallClock.UTC))
    }

    @Test fun `the times in a window, at most 400 unless asked`() {
        val to = Instant.parse("2027-01-01T00:00:00Z")
        assertEquals(
            listOf("2026-10-18T08:00:00Z", "2026-10-25T09:00:00Z", "2026-11-01T09:00:00Z").map(Instant::parse),
            Repeat.occurrencesBetween("FREQ=WEEKLY;BYDAY=SU;UNTIL=20261101", sunday, sunday, to, ams),
        )
        assertEquals(400, Repeat.occurrencesBetween("FREQ=MINUTELY", sunday, sunday, to, ams).size)
        assertEquals(2, Repeat.occurrencesBetween("FREQ=MINUTELY", sunday, sunday, to, ams, cap = 2).size)
        assertEquals(emptyList<Instant>(), Repeat.occurrencesBetween("onzin", sunday, sunday, to, ams))
    }

    @Test fun `the quick choices follow the start`() {
        val quick = Repeat.quickRules(sunday, ams)
        assertEquals(
            listOf("FREQ=DAILY", "FREQ=WEEKLY;BYDAY=SU", "FREQ=WEEKLY;INTERVAL=2;BYDAY=SU", "FREQ=MONTHLY;BYMONTHDAY=18", "FREQ=MONTHLY;BYDAY=3SU", "FREQ=YEARLY"),
            quick.map { it.rule },
        )
        assertEquals(Rhythm.Weeks(2, listOf(DayOfWeek.SUNDAY)), quick[2].label)
        assertEquals(Rhythm.MonthsOnWeekday(1, 3, DayOfWeek.SUNDAY), quick[4].label)
        assertEquals(Rhythm.Years(1, day = 18, month = 10), quick[5].label)
        // Every quick rule is a rule, and its label is what describe makes of it.
        for (q in quick) assertEquals(q.label, Repeat.describe(q.rule, sunday, ams).rhythm)
    }

    @Test fun `the custom panel builds a rule and reads it back`() {
        assertEquals("FREQ=WEEKLY;BYDAY=SU", Repeat.buildRule(CustomRepeat(), sunday, ams))
        assertEquals("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,SU", Repeat.buildRule(CustomRepeat(2, RepeatUnit.WEEK, listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY)), sunday, ams))
        assertEquals("FREQ=MONTHLY;BYDAY=3SU", Repeat.buildRule(CustomRepeat(unit = RepeatUnit.MONTH, monthMode = MonthMode.WEEKDAY), sunday, ams))
        assertEquals("FREQ=DAILY;INTERVAL=99", Repeat.buildRule(CustomRepeat(interval = 500, unit = RepeatUnit.DAY), sunday, ams))
        for (rule in listOf("FREQ=MINUTELY;INTERVAL=20", "FREQ=HOURLY", "FREQ=DAILY;INTERVAL=3", "FREQ=WEEKLY;BYDAY=TU,FR", "FREQ=MONTHLY;BYMONTHDAY=18", "FREQ=MONTHLY;BYDAY=3SU", "FREQ=YEARLY;INTERVAL=5")) {
            assertEquals(rule, Repeat.buildRule(Repeat.customState(rule, sunday, ams), sunday, ams))
        }
        assertEquals(CustomRepeat(1, RepeatUnit.WEEK, listOf(DayOfWeek.SUNDAY), MonthMode.DAY), Repeat.customState(null, sunday, ams))
    }

    @Test fun `the units of the custom panel`() {
        assertEquals(listOf("minuut", "uur", "dag", "week", "maand", "jaar"), RepeatUnit.entries.map { it.key })
        assertEquals(RepeatUnit.entries.toList(), Freq.entries.map(RepeatUnit::of))
        assertEquals(listOf("dag", "weekdag"), MonthMode.entries.map { it.key })
    }

    @Test fun `what the text of a rule is made of`() {
        assertEquals(RuleText(Rhythm.Days(1), null), Repeat.describe("FREQ=DAILY", sunday, ams))
        assertEquals(RuleText(Rhythm.Weeks(1, listOf(DayOfWeek.SUNDAY)), null), Repeat.describe("FREQ=WEEKLY", sunday, ams))
        assertEquals(
            RuleText(Rhythm.Hours(2), Until(LocalDate.of(2026, 12, 31), LocalTime.of(17, 5))),
            Repeat.describe("FREQ=HOURLY;INTERVAL=2;UNTIL=20261231T170500", sunday, ams),
        )
        // Late on Wednesday evening in New York is already Thursday the 29th in Amsterdam.
        val late = Instant.parse("2026-10-28T23:30:00Z")
        assertEquals(Rhythm.MonthsOnDay(1, 29), Repeat.describe("FREQ=MONTHLY", late, ams).rhythm)
        assertEquals(Rhythm.MonthsOnDay(1, 28), Repeat.describe("FREQ=MONTHLY", late, newYork).rhythm)
    }
}
