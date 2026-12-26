package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** [AiBudget] against `aiLeftText`, `resetText` and `usageBar` of public/aifeatures.js. */
class AiBudgetTest {
    @Test fun `what is left is only said below a quarter`() {
        assertNull(AiBudget.leftPercent(25_000.0, 100_000.0))
        assertEquals(24, AiBudget.leftPercent(24_999.0, 100_000.0))
        assertEquals(12, AiBudget.leftPercent(12_900.0, 100_000.0))
        assertEquals(0, AiBudget.leftPercent(0.0, 100_000.0))
        assertEquals("never below nothing", 0, AiBudget.leftPercent(-5.0, 100_000.0))
        for ((left, budget) in listOf(null to 5.0, 5.0 to null, 5.0 to 0.0)) assertNull(AiBudget.leftPercent(left, budget))
    }

    @Test fun `the bar is full at the budget, also over it, and without a budget`() {
        assertEquals(0.5, AiBudget.share(50.0, 100.0), 0.0)
        assertEquals(1.0, AiBudget.share(150.0, 100.0), 0.0)
        assertEquals(1.0, AiBudget.share(0.0, 0.0), 0.0)
    }

    @Test fun `hours until it is full again, rounded, none within the half hour or when it has passed`() {
        val now = Instant.parse("2030-01-09T10:15:00Z")
        fun hours(at: String) = AiBudget.hoursUntil(Instant.parse(at), now)
        assertEquals(13, hours("2030-01-09T23:00:00Z"))
        assertEquals(1, hours("2030-01-09T10:45:00Z"))
        assertEquals(0, hours("2030-01-09T10:44:00Z"))
        assertEquals(0, hours("2030-01-09T09:00:00Z"))
    }
}
