package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlTextTest {
    @Test fun `reads percent codes, a plus and what was never written in codes`() {
        assertEquals("", UrlText.decode(""))
        assertEquals("a b/é 😀", UrlText.decode("a%20b%2F%C3%A9+%F0%9F%98%80"))
        assertEquals("2026-12-01T10:00:00.000Z", UrlText.decode("2026-12-01T10%3A00%3A00.000Z"))
        assertEquals("bytes that are no letter become the replacement character", "\uFFFD(", UrlText.decode("%C3%28"))
    }

    @Test fun `a broken code gives nothing instead of stopping the app`() {
        for (broken in listOf("%", "%4", "a%zz", "%-1", "ok%20then%")) assertNull(broken, UrlText.decode(broken))
    }
}
