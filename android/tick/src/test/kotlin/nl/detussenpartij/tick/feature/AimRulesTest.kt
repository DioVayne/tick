package nl.detussenpartij.tick.feature

import androidx.compose.runtime.saveable.SaverScope
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.ai.Sorting
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.feature.aimanager.Ask
import nl.detussenpartij.tick.feature.aimanager.KindOfRound
import nl.detussenpartij.tick.feature.aimanager.KindOfRound.View
import nl.detussenpartij.tick.feature.aimanager.OldTasks
import nl.detussenpartij.tick.logic.AiSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Tidy up with the AI shows and which card comes when, without a screen (public/aimanager.js). */
class AimRulesTest {
    private fun task(id: String, minutes: Int? = null) = Task.fromJson(buildJsonObject {
        put("id", id)
        put("title", id)
        put("list", "Inbox")
        put("position", 1)
        if (minutes != null) {
            put("duration_min", minutes)
            put("duration_source", "ai")
        }
    })!!

    private fun old(vararg tasks: Task, sorting: Sorting? = null) = OldTasks(tasks.toList(), sorting)

    @Test fun `the front page - nothing to do, still sorting, or the question`() {
        assertEquals(Ask.Mode.EMPTY, Ask.of(old()).mode)
        assertEquals("nothing known yet, also without a connection", Ask.Mode.START, Ask.of(old(task("a"))).mode)
        assertEquals("only half an hour has no card", Ask.Mode.START, Ask.of(old(task("a", 30))).mode)
        val known = arrayOf(task("a", 10), task("b", 90), task("c", 30), task("d", 5))
        val ask = Ask.of(old(*known, sorting = Sorting(setOf("d"), total = 4, done = 4)))
        assertEquals(Ask.Mode.ASK, ask.mode)
        assertEquals(AiSort.Counts(small = 1, big = 1, unclear = 1, half = 1), ask.counts)
        val busy = Ask.of(old(*known, sorting = Sorting(total = 9, done = 4, left = 5)))
        assertEquals(Ask.Mode.START, busy.mode)
        assertTrue(busy.sorting)
        assertEquals("the kinds there are can be chosen meanwhile", listOf(AiSort.Kind.SMALL, AiSort.Kind.BIG), busy.counts.present)
        val rest = Ask.of(old(*known, sorting = Sorting(rest = true, total = 9, done = 4, left = 5)))
        assertEquals("the AI rests: what is known is what there is", Ask.Mode.ASK, rest.mode)
        assertFalse(rest.sorting)
        assertTrue(rest.rest)
    }

    @Test fun `each task of the kind comes once, with a moment of rest after five and at the end`() {
        val many = old(*Array(7) { task("s$it", 10) }, task("big", 90))
        var r = KindOfRound().next(many, AiSort.Kind.SMALL)
        assertEquals("s0", r.current)
        repeat(4) { r = r.handled(many, AiSort.Kind.SMALL) }
        assertEquals("s4", r.current)
        r = r.handled(many, AiSort.Kind.SMALL)
        assertEquals(View.PAUSE, r.view)
        r = r.next(many, AiSort.Kind.SMALL)
        assertEquals("s5", r.current)
        r = r.handled(many, AiSort.Kind.SMALL).handled(many, AiSort.Kind.SMALL)
        assertEquals(View.OUT, r.view)
        assertEquals(7, r.handled)
    }

    @Test fun `a round without a card goes back to the question, one that passed cards only too`() {
        assertEquals(View.NONE, KindOfRound().next(old(task("a", 90)), AiSort.Kind.SMALL).view)
        // The only task went away somewhere else: nothing was handled.
        val r = KindOfRound().next(old(task("a", 10)), AiSort.Kind.SMALL)
        assertEquals(View.NONE, r.next(old(), AiSort.Kind.SMALL).view)
    }

    @Test fun `where the round is survives the system stopping the app`() {
        val rounds = listOf(
            KindOfRound(),
            KindOfRound(View.CARD, 3, setOf("a", "b", "c"), "c", steps = true, asked = true, clear = true),
            KindOfRound(View.NOW, 0, setOf("a"), "a", KindOfRound.Doing("kid", "First step")),
        )
        for (r in rounds) {
            val saved = with(KindOfRound.Keeper) { SaverScope { true }.save(r) }!!
            assertEquals(r, KindOfRound.Keeper.restore(saved))
        }
    }
}
