package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Test

/** [TextCut]: shortening on whole characters, as a person sees them. */
class TextCutTest {
    private val house = "\uD83C\uDFE0" // one emoji, two units
    private val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67" // three people joined into one, eight units
    private val wave = "\uD83D\uDC4B\uD83C\uDFFD" // a hand with a skin colour, four units
    private val flag = "\uD83C\uDDF3\uD83C\uDDF1" // two letters that make one flag, four units
    private val e = "e\u0301" // an e with its accent apart

    @Test fun `a plain text is cut where asked`() {
        assertEquals("Groc", TextCut.to("Groceries", 4))
        assertEquals("Groceries", TextCut.to("Groceries", 9))
        assertEquals("Groceries", TextCut.to("Groceries", 100))
        assertEquals("", TextCut.to("Groceries", 0))
        assertEquals("", TextCut.to("Groceries", -3))
        assertEquals("", TextCut.to("", 5))
    }

    @Test fun `a character is never cut in half, whatever it is made of`() {
        for (whole in listOf(house, family, wave, flag, e)) {
            val text = "ab" + whole + "cd"
            for (max in 2 until 2 + whole.length) assertEquals("$whole at $max", "ab", TextCut.to(text, max))
            assertEquals("ab$whole", TextCut.to(text, 2 + whole.length))
            assertEquals("ab" + whole + "c", TextCut.to(text, 3 + whole.length))
        }
        assertEquals("nothing fits", "", TextCut.to(family + "x", 5))
        assertEquals("the second flag is left out whole", flag, TextCut.to(flag + flag, 6))
    }

    @Test fun `the next character is as long as it is`() {
        val text = "a" + house + family + e + "b"
        var at = 0
        val found = ArrayList<String>()
        while (at < text.length) {
            val next = TextCut.next(text, at)
            found += text.substring(at, next)
            at = next
        }
        assertEquals(listOf("a", house, family, e, "b"), found)
        assertEquals(0, TextCut.next("", 0))
    }
}
