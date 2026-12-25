package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** The Kotlin side of [RepeatRule]: the types. What the text means is in RepeatRuleGoldenTest. */
class RepeatRuleTest {
    @Test fun `a rule is read into its parts`() {
        assertEquals(RepeatRule(Freq.DAILY), RepeatRule.parse("FREQ=DAILY"))
        assertEquals(
            RepeatRule(Freq.WEEKLY, interval = 2, byDay = listOf(ByDay(DayOfWeek.MONDAY), ByDay(DayOfWeek.SUNDAY))),
            RepeatRule.parse("freq=weekly;byday=su,mo;interval=2"),
        )
        assertEquals(
            RepeatRule(Freq.MONTHLY, byDay = listOf(ByDay(DayOfWeek.FRIDAY, nth = -1)), until = Until(LocalDate.of(2026, 12, 31), LocalTime.of(17, 30))),
            RepeatRule.parse("FREQ=MONTHLY;BYDAY=-1FR;UNTIL=20261231T173000"),
        )
        assertEquals(RepeatRule(Freq.MONTHLY, byMonthDay = 31, until = Until(LocalDate.of(2024, 2, 29))), RepeatRule.parse("FREQ=MONTHLY;BYMONTHDAY=31;UNTIL=20240229"))
    }

    @Test fun `a rule built by hand is written in the canonical form`() {
        assertEquals("FREQ=DAILY", RepeatRule(Freq.DAILY).format())
        assertEquals("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,SU", RepeatRule(Freq.WEEKLY, 2, listOf(ByDay(DayOfWeek.SUNDAY), ByDay(DayOfWeek.MONDAY))).format())
        val monthly = RepeatRule(Freq.MONTHLY, byDay = listOf(ByDay(DayOfWeek.TUESDAY, 3)))
        assertEquals("FREQ=MONTHLY;BYDAY=3TU;UNTIL=20270101", monthly.copy(until = Until(LocalDate.of(2027, 1, 1))).format())
        assertEquals(monthly, RepeatRule.parse(monthly.format()))
    }

    @Test fun `a rule built by hand is not checked until it is read again`() {
        val both = RepeatRule(Freq.YEARLY, interval = 500, byDay = listOf(ByDay(DayOfWeek.MONDAY)), byMonthDay = 40)
        assertEquals("FREQ=YEARLY;INTERVAL=500;BYDAY=MO;BYMONTHDAY=40", both.format())
        assertThrows(InvalidRepeatRule::class.java) { RepeatRule.parse(both.format()) }
    }

    @Test fun `what is not a rule says which text it was`() {
        val e = assertThrows(InvalidRepeatRule::class.java) { RepeatRule.parse("FREQ=DAILY;COUNT=3") }
        assertEquals("FREQ=DAILY;COUNT=3", e.value)
        assertEquals("err.invalid_rule", e.key)
        val asArgument: IllegalArgumentException = e
        assertEquals("invalid repeat rule: FREQ=DAILY;COUNT=3", asArgument.message) // the English text of the key in public/i18n.js
    }

    @Test fun `per hour and per minute repeat within a day`() {
        assertEquals(listOf(Freq.MINUTELY, Freq.HOURLY), Freq.entries.filter { it.isSubDay })
        assertTrue(RepeatRule.isSubDay("FREQ=HOURLY;INTERVAL=4"))
        assertFalse(RepeatRule.isSubDay("FREQ=DAILY"))
    }

    @Test fun `weekday codes`() {
        assertEquals(listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU"), DayOfWeek.entries.map(RepeatRule::code))
    }
}
