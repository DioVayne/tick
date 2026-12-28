package nl.detussenpartij.tick.core.design

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the menu of a held task stands: never over the task while there is room above or under it. */
class MenuPlaceTest {
    private val phone = IntRect(0, 24, 400, 860)
    private val menu = IntSize(200, 150)

    private fun at(anchor: IntRect, free: IntRect = phone, size: IntSize = menu, above: Boolean = true, rtl: Boolean = false) =
        MenuPlace.at(anchor, free, size, above, gap = 6, edge = 8, inset = 12, rtl = rtl)

    private fun row(top: Int, height: Int = 60) = IntRect(8, top, 392, top + height)

    @Test fun `above a held task, where the hand is not`() {
        assertEquals(IntOffset(20, 400 - 6 - 150) to true, at(row(400)))
    }

    @Test fun `the first row has no room above it, then under it`() {
        assertEquals(IntOffset(20, 100 + 60 + 6) to false, at(row(100)))
    }

    @Test fun `a field opens its choices under it, and above it at the bottom of the screen`() {
        assertEquals(IntOffset(20, 466) to false, at(row(400), above = false))
        assertEquals(IntOffset(20, 780 - 156) to true, at(row(780), above = false))
    }

    @Test fun `on a phone on its side with room on neither side it leaves the beginning of the task free`() {
        val side = IntRect(0, 24, 800, 300)
        val (place, above) = at(IntRect(8, 120, 792, 200), side)
        assertTrue("more room above or under it", !above)
        assertEquals("in the window, at the far end", IntOffset(792 - 12 - 200, 300 - 8 - 150), place)
    }

    @Test fun `always whole in the window`() {
        for (top in -200..900 step 10) for (height in listOf(40, 300, 900)) for (above in listOf(true, false)) for (rtl in listOf(true, false)) {
            val anchor = row(top, height)
            val (place, _) = at(anchor, above = above, rtl = rtl)
            val said = "row at $top, $height high: $place"
            assertTrue(said, place.x >= 8 && place.x + menu.width <= 392)
            assertTrue(said, place.y >= 32 && place.y + menu.height <= 852)
            val roomAbove = anchor.top - 6 - menu.height >= 32
            val roomUnder = anchor.bottom + 6 + menu.height <= 852
            if (roomAbove || roomUnder) assertTrue("$said, over the task", place.y + menu.height <= anchor.top || place.y >= anchor.bottom)
        }
    }

    @Test fun `a window beside another one, and a menu wider than there is room`() {
        val half = IntRect(0, 0, 180, 500)
        assertEquals(8, at(IntRect(0, 300, 180, 340), half).first.x)
    }

    @Test fun `from right to left it stands at the right side`() {
        assertEquals(392 - 12 - 200, at(row(400), rtl = true).first.x)
    }
}
