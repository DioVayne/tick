package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [AiBudget] against `aiLeftText` and `usageBar` of public/aifeatures.js, and the percentage only the app shows. */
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

    @Test fun `how much is used, in words a person can use`() {
        assertEquals(AiBudget.Used.Percent(21), AiBudget.used(8_400.0, 40_000.0))
        assertEquals("nothing used", AiBudget.Used.Percent(0), AiBudget.used(0.0, 40_000.0))
        assertEquals("a little is not nothing", AiBudget.Used.Little, AiBudget.used(1.0, 40_000.0))
        assertEquals(AiBudget.Used.Little, AiBudget.used(399.0, 40_000.0))
        assertEquals(AiBudget.Used.Percent(1), AiBudget.used(400.0, 40_000.0))
        assertEquals("not full while there is something left", AiBudget.Used.Percent(99), AiBudget.used(39_999.0, 40_000.0))
        assertEquals(AiBudget.Used.Percent(100), AiBudget.used(40_000.0, 40_000.0))
        assertEquals("never more than all of it", AiBudget.Used.Percent(100), AiBudget.used(60_000.0, 40_000.0))
        assertEquals("no limit", AiBudget.Used.NoLimit, AiBudget.used(500.0, 0.0))
        assertEquals("what the server cannot mean counts as nothing", AiBudget.Used.Percent(0), AiBudget.used(-5.0, 40_000.0))
    }
}
