package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [Collation] where it is on its own: characters outside its table. Inside the table it is replayed against
 * `Intl.Collator` in CollationGoldenTest.
 */
class CollationTest {
    private fun all(a: String, b: String) = listOf(Collation.compareBase(a, b), Collation.compareAccent(a, b), Collation.compare(a, b))

    @Test fun `the three levels`() {
        assertEquals(listOf(0, 0, -1), all("werk", "Werk"))
        assertEquals(listOf(0, -1, -1), all("Cafe", "café"))
        assertEquals(listOf(-1, -1, -1), all("a b", "ab"))
        assertEquals(listOf(1, 1, 1), all("Werken", "werk"))
        assertEquals(listOf(0, 0, 0), all("é", "e\u0301"))
    }

    @Test fun `a writing outside the table comes after everything in it, by its place in Unicode`() {
        val hebrew = "\u05D0" // alef
        for (inTable in listOf("z", "Z", "ž", "ω", "я", "9", "~", "🏠")) assertEquals(inTable, listOf(1, 1, 1), all(hebrew, inTable))
        assertEquals(listOf(-1, -1, -1), all(hebrew, "\u05D1")) // alef, bet
        assertEquals(listOf(-1, -1, -1), all("\uAC00", "\uB098")) // Korean ga, na
        assertEquals(listOf(-1, -1, -1), all("\u4E2D", "\u65E5")) // Chinese
        assertEquals(listOf(-1, -1, -1), all("a\u05D0", "a\u05D1"))
        assertEquals(listOf(0, 0, 0), all("\u05D0\u05D1", "\u05D0\u05D1"))
    }

    @Test fun `outside the table a capital is a variant, an accent an accent, and a mark for the direction nothing`() {
        // Armenian ayb, small and capital.
        assertEquals(listOf(0, 0, -1), all("\u0561", "\u0531"))
        // Alef with a point under it.
        assertEquals(listOf(0, 1, 1), all("\u05D0\u05B0", "\u05D0"))
        assertEquals(listOf(-1, -1, -1), all("\u05D0\u05B0", "\u05D1"))
        // U+061C, the Arabic letter mark, is not seen.
        assertEquals(listOf(0, 0, 0), all("a\u061Cb", "ab"))
    }

    @Test fun `half a character does not break anything`() {
        assertEquals(listOf(0, 0, 0), all("a\uD83C", "a\uD83C"))
        assertEquals(listOf(-1, -1, -1), all("a", "a\uD83C"))
        assertEquals(listOf(1, 1, 1), all("\uDF89", "🏠"))
    }
}
