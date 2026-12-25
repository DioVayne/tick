package nl.detussenpartij.tick.core.tasklist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The colours of lists: the answers of `listColor` in public/lists.js for the same names (worked out with the JavaScript). */
class ListColorsTest {
    private fun hex(argb: Long?) = argb?.let { "#%06x".format(it and 0xFFFFFF) }

    @Test fun `every list gets the colour the web app gives it`() {
        val names = listOf("Inbox", "Home", "Work", "Groceries", "Garden", "Sanne", "Élan 🚲", "home")
        val expected = listOf(null, "#00b8d9", "#8bc34a", "#2e9d4f", "#5b5bd6", "#a1745a", "#378add", "#f49ac1")
        assertEquals(expected, names.map { hex(ListColors.of(it, names)) })
    }

    @Test fun `with more lists than colours the colours go round again`() {
        val many = List(16) { "List $it" }
        val expected = listOf(
            "#a36bf0", "#d6409f", "#f49ac1", "#a1745a", "#e5484d", "#f76b15", "#e8a317", "#5b5bd6",
            "#8bc34a", "#2e9d4f", "#d9c62b", "#8bc34a", "#2e9d4f", "#12a594", "#00b8d9", "#378add",
        )
        assertEquals(expected, many.map { hex(ListColors.of(it, many)) })
    }

    @Test fun `a list that is not among the names still gets its colour, and Inbox none`() {
        assertEquals("#378add", hex(ListColors.of("Other", listOf("Home", "Work"))))
        assertNull(ListColors.of("Inbox", listOf("Home")))
        assertNull(ListColors.of(" Inbox ", emptyList()))
    }
}
