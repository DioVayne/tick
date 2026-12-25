package nl.detussenpartij.tick.ui

import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.sharing.Person
import nl.detussenpartij.tick.feature.celebrate.Confetti
import nl.detussenpartij.tick.feature.share.ShareDraft
import nl.detussenpartij.tick.feature.sharedlists.MembersArg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/**
 * The small rules of sharing and the celebration that need no screen: the confetti of a tick with the numbers of
 * public/confetti.js (40 pieces, 1100 ms, up and out, falling, fading in the last 300 ms), what the composer keeps of
 * whom a new task is shared with, and what the members sheet is opened with.
 */
class SharePartsTest {
    private val pieces = Confetti.pieces(Random(7))

    @Test fun `a burst is forty pieces in the six colours, flying up and fanned out`() {
        assertEquals(40, pieces.size)
        assertEquals(Confetti.COLORS.toSet(), pieces.map { it.color }.toSet())
        for (p in pieces) {
            val speed = hypot(p.vx, p.vy)
            assertTrue("speed $speed", speed in 0.249f..0.601f)
            assertTrue("size ${p.w} x ${p.h}", p.w in 5f..9f && p.h in 3f..6f)
            assertTrue("spin ${p.spin}", abs(p.spin) <= 0.01f)
        }
        // Most go up at the start; some go to each side.
        assertTrue(pieces.count { it.vy < 0 } > 30)
        assertTrue(pieces.any { it.vx < 0 } && pieces.any { it.vx > 0 })
    }

    @Test fun `a piece starts where the box was tapped, rises and then falls`() {
        val up = pieces.first { it.vy < -0.3f }
        assertEquals(0f, Confetti.place(up, 0f).y, 0f)
        assertTrue(Confetti.place(up, 150f).y < 0)
        // Gravity wins before the end: it is lower than its highest point.
        assertTrue(Confetti.place(up, 1100f).y > Confetti.place(up, 250f).y)
        assertEquals(up.vx * 500f, Confetti.place(up, 500f).x, 0.001f)
    }

    @Test fun `it fades over the last moments and is gone when its time is up`() {
        assertEquals(1f, Confetti.alpha(0f), 0f)
        assertEquals(1f, Confetti.alpha(800f), 0f)
        assertEquals(0.5f, Confetti.alpha(950f), 0.001f)
        assertEquals(0f, Confetti.alpha(1100f), 0f)
        assertEquals(0f, Confetti.alpha(5000f), 0f)
    }

    @Test fun `whom a new task is shared with - a person by id, something typed as it was typed`() {
        assertEquals("to_user" to "u2", ShareDraft.who(ShareDraft.of(Person("u2", "Alex"))))
        assertEquals("to" to "alex@example.com", ShareDraft.who(ShareDraft.of("alex@example.com")))
        assertNull(ShareDraft.who(JsonObject(emptyMap())))
    }

    @Test fun `the members sheet opens for a list by its name, and from Leave with the question at once`() {
        assertEquals("Groceries", MembersArg.name("Groceries"))
        assertFalse(MembersArg.leaving("Groceries"))
        assertEquals("Groceries", MembersArg.name("Groceries" + MembersArg.LEAVE))
        assertTrue(MembersArg.leaving("Groceries" + MembersArg.LEAVE))
        assertEquals("", MembersArg.name(null))
        assertFalse(MembersArg.leaving(null))
    }
}
