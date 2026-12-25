package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The Kotlin side of [Review]: the moment is an argument, the settings a type. What is old is in ReviewGoldenTest. */
class ReviewTest {
    private data class Task(
        override val id: String,
        override val createdAt: Instant,
        override val reviewedAt: Instant? = null,
        override val list: String = "Werk",
        override val isSubtask: Boolean = false,
        override val done: Boolean = false,
        override val pinned: Boolean = false,
        override val repeats: Boolean = false,
        override val remindAt: Instant? = null,
        override val position: Double = 5_000_000.0,
    ) : ReviewTask

    private val now = Instant.parse("2026-11-03T12:00:00Z")
    private fun daysAgo(n: Long) = now.minusMillis(n * Review.DAY_MS)

    @Test fun `the settings have defaults`() {
        assertEquals(ReviewPrefs(on = true, newDays = 14, seenDays = 30), ReviewPrefs())
        assertEquals(ReviewPrefs(), ReviewPrefs.of(null, null, null))
        assertEquals(ReviewPrefs(on = false, newDays = 7, seenDays = 30), ReviewPrefs.of(false, 7, null))
    }

    @Test fun `old from exactly the number of days`() {
        assertTrue(Review.isStale(Task("a", daysAgo(14)), ReviewPrefs(), emptySet(), now))
        assertFalse(Review.isStale(Task("a", daysAgo(14).plusMillis(1)), ReviewPrefs(), emptySet(), now))
        assertFalse(Review.isStale(Task("a", daysAgo(100), reviewedAt = daysAgo(29)), ReviewPrefs(), emptySet(), now))
        assertFalse(Review.isStale(Task("a", daysAgo(100)), ReviewPrefs(), setOf("Werk"), now))
        assertEquals(100, Review.staleDays(Task("a", daysAgo(100)), now))
        assertEquals(-1, Review.staleDays(Task("a", now.plusMillis(1)), now))
    }

    @Test fun `the old tasks come back as they were given, oldest first`() {
        val a = Task("a", daysAgo(50))
        val b = Task("b", daysAgo(90))
        val given = listOf(a, Task("new", daysAgo(1)), b)
        val old = Review.staleTasks(given, ReviewPrefs(), emptySet(), now)
        assertEquals(listOf("b", "a"), old.map { it.id })
        assertSame(b, old[0])
    }

    @Test fun `to the top - a million above the highest of the others`() {
        val me = Task("me", daysAgo(1), position = 9_000_000.0)
        assertEquals(4_000_000.0, Review.topOf(me, listOf(Task("x", daysAgo(1), position = 5_000_000.0), me)), 0.0)
        assertEquals(9_000_000.0, Review.topOf(me, listOf(me)), 0.0)
    }
}
