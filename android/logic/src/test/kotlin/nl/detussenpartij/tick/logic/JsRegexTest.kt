package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Js.regex]: a JavaScript regular expression with JavaScript's meaning. The ports that use it have golden tests. */
class JsRegexTest {
    @Test fun `white space and digits are those of JavaScript`() {
        val space = Js.regex("^\\s$")
        for (c in "\t\n\u000B\u000C\r \u00A0\u1680\u2000\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF") assertTrue("U+%04X".format(c.code), space.containsMatchIn(c.toString()))
        for (c in "\u001C\u001F\u0085\u180E\u200B\u2060x") assertFalse("U+%04X".format(c.code), space.containsMatchIn(c.toString()))
        assertTrue(Js.regex("^[^\\s<]+$").containsMatchIn("a\u200Bb"))
        assertFalse(Js.regex("^[^\\s<]+$").containsMatchIn("a\u00A0b"))
        assertTrue(Js.regex("^\\d{2}$").containsMatchIn("42"))
        assertFalse(Js.regex("^\\d{2}$").containsMatchIn("\u0664\u0662"))
        assertTrue(Js.regex("^[x\\d]+$").containsMatchIn("4x2"))
    }

    @Test fun `a dot stops at JavaScript's line ends and the end is the very end`() {
        assertEquals("a\u0085b", Js.regex("^(.*)").find("a\u0085b\nc")?.value)
        assertEquals("a", Js.regex("^(.*)").find("a\u2028b")?.value)
        assertTrue(Js.regex("^a$").containsMatchIn("a"))
        assertFalse(Js.regex("^a$").containsMatchIn("a\n"))
        assertFalse(Js.regex("^a$").containsMatchIn("a\r"))
        assertFalse(Js.regex("^a").containsMatchIn("b\na"))
    }

    @Test fun `ignoring case pairs the letters JavaScript pairs`() {
        val word = Js.regex("^(?:week|sep|\u00e9\u00e9n|[ap]m)$", ignoreCase = true)
        for (s in listOf("week", "WEEK", "wee\u212A", "Sep", "\u017Fep", "\u00C9\u00e9n", "PM", "aM")) assertTrue(s, word.containsMatchIn(s))
        // Not the Turkish i's, and not an accent more or less.
        for (s in listOf("w\u0115ek", "een", "\u00e9en", "bm")) assertFalse(s, word.containsMatchIn(s))
        val i = Js.regex("^in$", ignoreCase = true)
        assertTrue(i.containsMatchIn("IN"))
        assertFalse(i.containsMatchIn("\u0131n"))
        assertFalse(i.containsMatchIn("\u0130n"))
        // Without the flag a letter is itself.
        assertFalse(Js.regex("^in$").containsMatchIn("IN"))
    }

    @Test fun `marks in a class are themselves`() {
        val re = Js.regex("^[-*+&\\]\\[^]+$")
        assertTrue(re.containsMatchIn("-*+&][^"))
        assertFalse(re.containsMatchIn("a"))
        assertTrue(Js.regex("^[^\\]]+$").containsMatchIn("a[b"))
        assertTrue(Js.regex("^#{1,3} x{2,}$").containsMatchIn("## xx"))
    }

    @Test fun `what it does not know it refuses`() {
        for (source in listOf("\\bword\\b", "\\w+", "a\\", "[abc", "(?<name>a)", "(?i)a", "a{x}", "\\p", "[]a]", "\\S", "\\D")) {
            assertThrows(source, IllegalArgumentException::class.java) { Js.regex(source) }
        }
        // A letter it has no pair for, and a range of letters, when ignoring case.
        for (source in listOf("\u00fc", "[a-z]")) assertThrows(source, IllegalArgumentException::class.java) { Js.regex(source, ignoreCase = true) }
    }
}
