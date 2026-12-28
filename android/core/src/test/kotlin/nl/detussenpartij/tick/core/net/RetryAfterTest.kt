package nl.detussenpartij.tick.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RetryAfterTest {
    private fun ms(value: String, vararg more: Pair<String, String>) = RetryAfter.ms(mapOf("retry-after" to listOf(value)) + more.map { (k, v) -> k to listOf(v) }, now = 0)

    @Test fun `seconds, or a date against the answer's own clock`() {
        assertEquals(120_000L, ms("120"))
        assertEquals(0L, ms(" 0 "))
        assertEquals(90_000L, ms("Mon, 07 Jan 2030 09:01:30 GMT", "date" to "Mon, 07 Jan 2030 09:00:00 GMT"))
        assertEquals("a moment that has passed", 0L, ms("Mon, 07 Jan 2030 08:00:00 GMT", "date" to "Mon, 07 Jan 2030 09:00:00 GMT"))
        assertEquals("not for ever", 24 * 60 * 60_000L, ms("99999999999999999999999"))
        for (odd in listOf("", "soon", "-5", "1.5")) assertNull(odd, ms(odd))
        assertNull(RetryAfter.ms(emptyMap()))
    }
}
