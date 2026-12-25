package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ReviewRound]: the round of public/manager.js without a screen (`startRound`, `showCard`, `done`, `ageText`, the
 * description on a card and `saveDays`). The web app has no test of its own for these: they are private to the page.
 */
class ReviewRoundTest {
    @Test fun `nothing old - no round`() {
        assertNull(ReviewRound.start(emptyList()))
        assertEquals(ReviewRound(listOf("a", "b")), ReviewRound.start(listOf("a", "b")))
    }

    @Test fun `three cards with three choices give the summary`() {
        var r = ReviewRound.start(listOf("a", "b", "c"))!!
        val open = setOf("a", "b", "c")
        assertEquals("a", r.settle(open).current)
        r = r.chose(ReviewChoice.PLANNED)
        assertEquals("b", r.settle(open).current)
        r = r.chose(ReviewChoice.KEPT)
        assertEquals("c", r.settle(open - "b").current)
        assertFalse(r.finished)
        r = r.chose(ReviewChoice.DELETED).settle(open)
        assertTrue(r.finished)
        assertNull(r.current)
        assertEquals(ReviewTally(planned = 1, top = 0, deleted = 1, kept = 1), r.tally)
        assertEquals(3, r.tally.total)
    }

    @Test fun `a task that is gone meanwhile is passed over without counting`() {
        val r = ReviewRound.start(listOf("a", "b", "c"))!!
        // b was ticked on another phone while a was on the card.
        val after = r.chose(ReviewChoice.TOP).settle(setOf("a", "c"))
        assertEquals("c", after.current)
        assertEquals(ReviewTally(top = 1), after.tally)
        // Everything gone: straight to the summary.
        assertTrue(r.settle(emptySet()).finished)
        assertEquals(ReviewTally(), r.settle(emptySet()).tally)
    }

    @Test fun `settling a round that stands on an open task changes nothing`() {
        val r = ReviewRound(listOf("a", "b"), index = 1)
        assertSame(r, r.settle(setOf("b")))
    }

    @Test fun `the age in days, weeks and months`() {
        assertEquals(ReviewAge(ReviewAge.Unit.DAYS, 1), ReviewRound.age(1))
        assertEquals(ReviewAge(ReviewAge.Unit.DAYS, 13), ReviewRound.age(13))
        assertEquals(ReviewAge(ReviewAge.Unit.WEEKS, 2), ReviewRound.age(14))
        assertEquals(ReviewAge(ReviewAge.Unit.WEEKS, 8), ReviewRound.age(59))
        assertEquals(ReviewAge(ReviewAge.Unit.MONTHS, 2), ReviewRound.age(60))
        assertEquals(ReviewAge(ReviewAge.Unit.MONTHS, 4), ReviewRound.age(125))
    }

    @Test fun `a long description is cut off at 140 characters`() {
        assertNull(ReviewRound.excerpt(null))
        assertNull(ReviewRound.excerpt("  \n "))
        assertEquals("Call first", ReviewRound.excerpt("  Call first \n"))
        val long = "word ".repeat(40)
        val cut = ReviewRound.excerpt(long)!!
        assertEquals(long.substring(0, 140).trimEnd() + "…", cut)
        assertTrue(cut.length <= 141)
        assertEquals("x".repeat(140), ReviewRound.excerpt("x".repeat(140)))
    }

    @Test fun `days are a whole number from 1 to 365`() {
        assertEquals(14, ReviewRound.days("14"))
        assertEquals(1, ReviewRound.days(" 1 "))
        assertEquals(365, ReviewRound.days("365"))
        for (bad in listOf("", " ", "0", "366", "-3", "1.5", "ten", "1000")) assertNull(bad, ReviewRound.days(bad))
    }
}
