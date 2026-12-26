package nl.detussenpartij.tick.logic

import nl.detussenpartij.tick.logic.TaskDuration.Amount
import nl.detussenpartij.tick.logic.TaskDuration.Length
import nl.detussenpartij.tick.logic.TaskDuration.Unit.HOUR
import nl.detussenpartij.tick.logic.TaskDuration.Unit.HOURS
import nl.detussenpartij.tick.logic.TaskDuration.Unit.MINUTES
import org.junit.Assert.assertEquals
import org.junit.Test

/** [TaskDuration] against the rules of public/aiduration.js (test/aiduration.test.ts has the server's side). */
class TaskDurationTest {
    @Test fun `estimated, chosen by hand, or the standard half hour`() {
        assertEquals(Length(45, estimated = true, user = false), TaskDuration.of(45, "ai"))
        assertEquals(Length(60, estimated = false, user = true), TaskDuration.of(60, "user"))
        assertEquals("a length nobody claims", Length(20, estimated = false, user = false), TaskDuration.of(20, null))
        for (nothing in listOf(null, 0, -5)) for (source in listOf(null, "ai", "user")) assertEquals(Length(30, estimated = false, user = false), TaskDuration.of(nothing, source))
    }

    @Test fun `minutes to an hour, then hours with at most one decimal`() {
        fun en(n: Int) = TaskDuration.amount(n, '.')
        assertEquals(listOf("5", "15", "30", "59").map { Amount(it, MINUTES) }, listOf(5, 15, 30, 59).map(::en))
        assertEquals(Amount("1", HOUR), en(60))
        assertEquals(Amount("2", HOURS), en(120))
        assertEquals(Amount("1.5", HOURS), en(90))
        assertEquals(Amount("1,5", HOURS), TaskDuration.amount(90, ','))
        assertEquals(Amount("24", HOURS), en(1440))
    }

    /** What `(n / 60).toLocaleString('en-GB', { maximumFractionDigits: 1 })` gives: rounded to the nearest tenth, a half one upwards. */
    @Test fun `rounded as the web app rounds`() {
        val web = mapOf(61 to "1", 62 to "1", 63 to "1.1", 75 to "1.3", 81 to "1.4", 100 to "1.7", 117 to "2", 125 to "2.1", 1437 to "24", 1436 to "23.9")
        assertEquals(web, web.mapValues { (n, _) -> TaskDuration.amount(n, '.').number })
    }
}
