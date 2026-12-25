package nl.detussenpartij.tick.core.pickers

import nl.detussenpartij.tick.logic.MonthMode
import nl.detussenpartij.tick.logic.Repeat
import nl.detussenpartij.tick.logic.RepeatRule
import nl.detussenpartij.tick.logic.RepeatUnit
import nl.detussenpartij.tick.logic.Rhythm
import nl.detussenpartij.tick.logic.WeekStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The repeat picker's state: the quick choices, the "Custom…" panel and the end of a rule, as public/repeatpicker.js. */
class RepeatPickerStateTest {
    private fun state(current: String? = null, start: Instant = NOW, zone: ZoneId = AMSTERDAM) = RepeatPickerState(current, start, NOW, zone, WeekStart.MON)

    /** Starts on days that matter: a plain Wednesday, the 31st, a leap day, a Sunday, the days the clock changes, and late at night. */
    private val starts = listOf(
        NOW,
        Instant.parse("2030-01-31T08:00:00Z"),
        Instant.parse("2032-02-29T12:00:00Z"),
        Instant.parse("2030-06-02T07:00:00Z"),
        Instant.parse("2030-03-31T00:30:00Z"),
        Instant.parse("2030-10-27T00:30:00Z"),
        Instant.parse("2030-12-31T23:30:00Z"), // already 1 January in Amsterdam
    )

    @Test fun `the quick choices are those of the day of the start`() {
        val state = state()
        assertEquals(
            listOf("FREQ=DAILY", "FREQ=WEEKLY;BYDAY=WE", "FREQ=WEEKLY;INTERVAL=2;BYDAY=WE", "FREQ=MONTHLY;BYMONTHDAY=9", "FREQ=MONTHLY;BYDAY=2WE", "FREQ=YEARLY"),
            state.choices.map { it.rule },
        )
        assertEquals(Rhythm.Weeks(2, listOf(DayOfWeek.WEDNESDAY)), state.choices[2].label)
        assertTrue(state.noneOn)
        assertTrue(state.choices.none { it.on })
        assertEquals(LocalDate.of(2030, 1, 9), state.firstDay)
        // The day counts in Tick's zone: half past eleven at night UTC on New Year's Eve is 1 January.
        val newYear = state(start = starts.last())
        assertEquals(LocalDate.of(2031, 1, 1), newYear.firstDay)
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=1", newYear.choices[3].rule)
        // From the 29th the weekday of the month is the last one.
        assertEquals("FREQ=MONTHLY;BYDAY=-1TH", state(start = starts[1]).choices[4].rule)
    }

    @Test fun `the rule the task has is marked`() {
        val state = state("FREQ=WEEKLY;BYDAY=WE")
        assertFalse(state.noneOn)
        assertEquals(listOf(false, true, false, false, false, false), state.choices.map { it.on })
        // A rule that is no quick choice marks none of them.
        assertTrue(state("FREQ=WEEKLY;BYDAY=MO,FR").choices.none { it.on })
        // An empty rule is no rule.
        assertTrue(state("").noneOn)
        assertNull(state("").current)
    }

    @Test fun `a quick choice keeps the end of the rule there is`() {
        val state = state("FREQ=DAILY;UNTIL=20301231")
        assertEquals("FREQ=DAILY;UNTIL=20301231", state.choices[0].rule)
        assertTrue(state.choices[0].on)
        assertEquals("FREQ=WEEKLY;INTERVAL=2;BYDAY=WE;UNTIL=20301231", state.choices[2].rule)
        assertEquals("FREQ=YEARLY;UNTIL=20301231", state.choices[5].rule)
        assertEquals(LocalDate.of(2030, 12, 31), state.untilDay)
        // Without a rule there is no end to keep.
        assertEquals("FREQ=YEARLY", state().choices[5].rule)
    }

    @Test fun `every quick rule comes back the same from the Custom panel`() {
        for (start in starts) {
            for (quick in Repeat.quickRules(start, AMSTERDAM)) {
                val state = state(quick.rule, start)
                state.openCustom()
                assertEquals("$start ${quick.rule}", quick.rule, state.build())
                assertEquals(RepeatPage.CUSTOM, state.page)
            }
        }
    }

    @Test fun `custom rules come back the same from the Custom panel`() {
        val rules = listOf(
            "FREQ=MINUTELY;INTERVAL=15",
            "FREQ=HOURLY;INTERVAL=2",
            "FREQ=HOURLY;UNTIL=20300110T180000",
            "FREQ=MINUTELY;INTERVAL=30;UNTIL=20300109T235900",
            "FREQ=DAILY;INTERVAL=3",
            "FREQ=DAILY;UNTIL=20301231",
            "FREQ=WEEKLY;BYDAY=MO,WE,FR",
            "FREQ=WEEKLY;INTERVAL=4;BYDAY=SA,SU",
            "FREQ=WEEKLY;INTERVAL=99;BYDAY=TU;UNTIL=20310101",
            "FREQ=MONTHLY;INTERVAL=3;BYMONTHDAY=9",
            "FREQ=MONTHLY;INTERVAL=2;BYDAY=2WE",
            "FREQ=MONTHLY;BYDAY=2WE;UNTIL=20320229",
            "FREQ=YEARLY;INTERVAL=5",
        )
        for (rule in rules) {
            val state = state(rule)
            state.openCustom()
            assertEquals(rule, rule, state.build())
            // And once more after a rotation.
            assertEquals(rule, rule, RepeatPickerState.saver(rule, NOW, NOW, AMSTERDAM, WeekStart.MON).roundTrip(state).build())
        }
    }

    @Test fun `the panel writes a rule in its canonical form`() {
        val state = state("interval=2;freq=weekly;byday=fr,mo")
        state.openCustom()
        assertEquals(2, state.count)
        assertEquals(RepeatUnit.WEEK, state.unit)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), state.days)
        assertEquals(RepeatRule.normalize("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,FR"), state.build())
    }

    @Test fun `without a rule the panel starts at every week on the day of the start`() {
        val state = state()
        state.openCustom()
        assertEquals("1", state.interval)
        assertEquals(RepeatUnit.WEEK, state.unit)
        assertEquals(setOf(DayOfWeek.WEDNESDAY), state.days)
        assertEquals(MonthMode.DAY, state.monthMode)
        assertEquals("FREQ=WEEKLY;BYDAY=WE", state.build())
        // A text that is not a rule does the same, and the list still works.
        val odd = state("every now and then")
        odd.openCustom()
        assertEquals("FREQ=WEEKLY;BYDAY=WE", odd.build())
        assertEquals("FREQ=DAILY", odd.choices[0].rule)
    }

    @Test fun `the choices of the panel make the rule`() {
        val state = state()
        state.openCustom()
        state.typeInterval("3")
        state.toggleDay(DayOfWeek.MONDAY)
        state.toggleDay(DayOfWeek.SUNDAY)
        assertEquals("FREQ=WEEKLY;INTERVAL=3;BYDAY=MO,WE,SU", state.build())
        state.pickUnit(RepeatUnit.MONTH)
        assertEquals("FREQ=MONTHLY;INTERVAL=3;BYMONTHDAY=9", state.build())
        assertEquals(9, state.monthDay)
        state.pickMonthMode(MonthMode.WEEKDAY)
        assertEquals("FREQ=MONTHLY;INTERVAL=3;BYDAY=2WE", state.build())
        assertEquals(2, state.monthNth)
        assertEquals(DayOfWeek.WEDNESDAY, state.startWeekday)
        state.pickUnit(RepeatUnit.YEAR)
        state.typeInterval("1")
        assertEquals("FREQ=YEARLY", state.build())
        state.pickUnit(RepeatUnit.DAY)
        assertEquals("FREQ=DAILY", state.build())
        // On the 31st the weekday of the month is the last one.
        assertEquals(-1, state(start = starts[1]).monthNth)
    }

    @Test fun `a monthly rule takes its day from the start, as the web app does`() {
        val state = state("FREQ=MONTHLY;BYMONTHDAY=15")
        state.openCustom()
        assertEquals(MonthMode.DAY, state.monthMode)
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=9", state.build())
    }

    @Test fun `at least one weekday stays on`() {
        val state = state()
        state.openCustom()
        state.toggleDay(DayOfWeek.WEDNESDAY)
        assertEquals(setOf(DayOfWeek.WEDNESDAY), state.days)
        state.toggleDay(DayOfWeek.FRIDAY)
        state.toggleDay(DayOfWeek.WEDNESDAY)
        assertEquals(setOf(DayOfWeek.FRIDAY), state.days)
        assertEquals("FREQ=WEEKLY;BYDAY=FR", state.build())
    }

    @Test fun `the number is one to ninety-nine`() {
        val state = state()
        state.openCustom()
        state.typeInterval("12abc3")
        assertEquals("12", state.interval)
        state.typeInterval("")
        assertEquals(0, state.count)
        // An empty field is every one, a zero too.
        assertEquals("FREQ=WEEKLY;BYDAY=WE", state.build())
        state.typeInterval("0")
        assertEquals("FREQ=WEEKLY;BYDAY=WE", state.build())
        state.typeInterval("99")
        assertEquals("FREQ=WEEKLY;INTERVAL=99;BYDAY=WE", state.build())
    }

    @Test fun `an end date in the panel`() {
        val state = state("FREQ=DAILY")
        state.openCustom()
        assertNull(state.untilDay)
        assertFalse(state.timed)
        state.editUntil(UntilPart.DATE)
        assertEquals(UntilPart.DATE, state.editing)
        state.pickUntilDay(LocalDate.of(2030, 2, 28))
        assertNull(state.editing)
        assertEquals("2030-02-28", state.untilValue())
        assertEquals("FREQ=DAILY;UNTIL=20300228", state.build())
        // A day before the first day is the first day.
        state.pickUntilDay(LocalDate.of(2029, 12, 25))
        assertEquals(LocalDate.of(2030, 1, 9), state.untilDay)
        state.pickUntilDay(null)
        assertEquals("", state.untilValue())
        assertEquals("FREQ=DAILY", state.build())
    }

    @Test fun `a rule per hour or minute ends at a time`() {
        val state = state("FREQ=DAILY;UNTIL=20300301")
        state.openCustom()
        state.pickUnit(RepeatUnit.HOUR)
        assertTrue(state.timed)
        // A date alone counts to the end of that day.
        assertEquals(LocalTime.of(23, 59), state.untilTime)
        assertEquals("FREQ=HOURLY;UNTIL=20300301T235900", state.build())
        state.pickUntilTime(LocalTime.of(18, 0))
        assertEquals("2030-03-01T18:00", state.untilValue())
        // Back to days the time is not part of the end any more.
        state.pickUnit(RepeatUnit.DAY)
        assertFalse(state.timed)
        assertEquals("FREQ=DAILY;UNTIL=20300301", state.build())
    }

    @Test fun `a time without a date ends on the first day`() {
        val state = state()
        state.openCustom()
        state.pickUnit(RepeatUnit.MINUTE)
        state.typeInterval("30")
        assertEquals("", state.untilValue())
        state.editUntil(UntilPart.TIME)
        state.pickUntilTime(LocalTime.of(17, 30))
        assertNull(state.editing)
        assertEquals(LocalDate.of(2030, 1, 9), state.untilDay)
        assertEquals("FREQ=MINUTELY;INTERVAL=30;UNTIL=20300109T173000", state.build())
        // Taking the date away takes the time away too.
        state.pickUntilDay(null)
        assertNull(state.untilTime)
        assertEquals("FREQ=MINUTELY;INTERVAL=30", state.build())
    }

    @Test fun `the end of the rule there is can change in the list`() {
        val state = state("FREQ=WEEKLY;BYDAY=WE;UNTIL=20300630")
        assertEquals(LocalDate.of(2030, 6, 30), state.untilDay)
        assertFalse(state.timed)
        assertFalse(state.untilChanged)
        state.pickUntilDay(LocalDate.of(2030, 9, 1))
        assertTrue(state.untilChanged)
        assertEquals("FREQ=WEEKLY;BYDAY=WE;UNTIL=20300901", state.ruleWithEnd())
        state.pickUntilDay(null)
        assertEquals("FREQ=WEEKLY;BYDAY=WE", state.ruleWithEnd())
        // Without a rule there is nothing to end.
        assertNull(state().ruleWithEnd())
        assertFalse(state().untilChanged)
    }

    @Test fun `in the list a rule per hour shows its end time`() {
        val state = state("FREQ=HOURLY;INTERVAL=2;UNTIL=20300110T180000")
        assertTrue(state.timed)
        assertEquals(LocalDate.of(2030, 1, 10), state.untilDay)
        assertEquals(LocalTime.of(18, 0), state.untilTime)
        assertFalse(state.untilChanged)
        state.pickUntilTime(LocalTime.of(20, 30))
        assertTrue(state.untilChanged)
        assertEquals("FREQ=HOURLY;INTERVAL=2;UNTIL=20300110T203000", state.ruleWithEnd())
        // Without an end there is no time either, until a date is picked.
        val open = state("FREQ=HOURLY")
        assertTrue(open.timed)
        assertNull(open.untilTime)
        open.pickUntilDay(LocalDate.of(2030, 1, 12))
        assertEquals("FREQ=HOURLY;UNTIL=20300112T235900", open.ruleWithEnd())
    }

    @Test fun `back goes from the end to the page, and from the panel to the list`() {
        val state = state("FREQ=DAILY;UNTIL=20300301")
        assertFalse(state.back())
        state.openCustom()
        state.pickUntilDay(LocalDate.of(2030, 5, 5))
        state.editUntil(UntilPart.DATE)
        assertTrue(state.back())
        assertNull(state.editing)
        assertEquals(RepeatPage.CUSTOM, state.page)
        assertTrue(state.back())
        assertEquals(RepeatPage.LIST, state.page)
        // What was chosen in the panel is gone: the list shows the end of the rule again.
        assertEquals(LocalDate.of(2030, 3, 1), state.untilDay)
        assertFalse(state.untilChanged)
        assertFalse(state.back())
    }

    @Test fun `what was chosen survives a rotation`() {
        val state = state("FREQ=DAILY")
        state.openCustom()
        state.typeInterval("6")
        state.pickUnit(RepeatUnit.HOUR)
        state.pickUntilDay(LocalDate.of(2030, 4, 4))
        state.pickUntilTime(LocalTime.of(8, 15))
        state.editUntil(UntilPart.TIME)
        val back = RepeatPickerState.saver("FREQ=DAILY", NOW, NOW, AMSTERDAM, WeekStart.MON).roundTrip(state)
        assertEquals(RepeatPage.CUSTOM, back.page)
        assertEquals(UntilPart.TIME, back.editing)
        assertEquals("FREQ=HOURLY;INTERVAL=6;UNTIL=20300404T081500", back.build())
        // The list too, with nothing chosen.
        val list = RepeatPickerState.saver(null, NOW, NOW, AMSTERDAM, WeekStart.SUN).roundTrip(RepeatPickerState(null, NOW, NOW, AMSTERDAM, WeekStart.SUN))
        assertEquals(RepeatPage.LIST, list.page)
        assertNull(list.editing)
        assertNull(list.untilDay)
        assertEquals(WeekStart.SUN, list.weekStart)
    }

    @Test fun `today is the day it is now, not the day of the start`() {
        val state = RepeatPickerState("FREQ=DAILY", Instant.parse("2030-02-01T09:00:00Z"), NOW, AMSTERDAM, WeekStart.MON)
        assertEquals(LocalDate.of(2030, 1, 9), state.today)
        assertEquals(LocalDate.of(2030, 2, 1), state.firstDay)
    }
}
