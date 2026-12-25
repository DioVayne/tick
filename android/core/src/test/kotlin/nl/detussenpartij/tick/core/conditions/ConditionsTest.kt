package nl.detussenpartij.tick.core.conditions

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalTime

/**
 * [Conditions] and [CondRules]: public/condall.js (`comboOf`, `condState`, `summary`'s choice of sentence, `chain`,
 * `setAll`) against the routes of src/condall.ts (`GET /api/condall`, `PUT /api/condall/tasks/:id`;
 * test/condall.test.ts, test/condall-both.test.ts and test/condall-chain.test.ts).
 */
class ConditionsTest {
    private val place = TickJson.parseToJsonElement("""{"name":"Station","lat":52.1,"lng":5.1,"radius":500,"trigger":"enter"}""")
    private val time = "remind_at" to str("2030-01-07T17:00:00.000Z")

    private fun rig(answer: String? = """{"tasks":["a"],"held":{"a":{"name":"Sam comes home","at":"2030-01-07T08:00:00.000Z","rep":null,"now":true}},"app":true,"appBoth":false}""") = Rig().also { rig ->
        rig.server.put(task("a", time), task("b", time, "location" to place))
        runBlocking { rig.repo.refresh() }
        rig.transport.clear()
        rig.server.intercept = { r ->
            val line = r.line()
            when {
                !line.contains("/api/condall") -> null
                answer == null -> refusal(404, "err.not_found")
                line == "GET /api/condall" -> json(answer)
                line == "PUT /api/condall/tasks/b" -> json("""{"ok":true}""")
                else -> refusal(400, "err.condall_one_kind", "one kind")
            }
        }
    }

    @Test fun `which conditions a task combines`() {
        assertEquals(Combo.PLACE, CondRules.combo(place = true, time = true, trigger = false))
        assertEquals(Combo.HA, CondRules.combo(place = false, time = true, trigger = true))
        assertEquals(Combo.BOTH, CondRules.combo(place = true, time = true, trigger = true))
        assertEquals(Combo.BOTH, CondRules.combo(place = true, time = false, trigger = true))
        // One kind only, or nothing: no choice.
        assertNull(CondRules.combo(place = true, time = false, trigger = false))
        assertNull(CondRules.combo(place = false, time = false, trigger = true))
        assertNull(CondRules.combo(place = false, time = true, trigger = false))
    }

    @Test fun `the server's answer, kept on the phone`() = runBlocking {
        val rig = rig()
        assertFalse(rig.repo.conditions.state.first().loaded)
        assertTrue(rig.repo.conditions.refresh() is Online.Ok)
        val s = rig.repo.conditions.state.first()
        assertEquals(setOf("a"), s.all)
        assertTrue(s.app)
        assertFalse(s.appBoth)
        assertEquals(Held("Sam comes home", Instant.parse("2030-01-07T08:00:00Z"), null, true), s.held["a"])
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.conditions.refresh())
        assertEquals(setOf("a"), rig.repo.conditions.state.first().all)
    }

    @Test fun `a Tick without the routes shows nothing`() = runBlocking {
        val rig = rig(answer = null)
        assertEquals(Online.Refused("err.not_found", "no"), rig.repo.conditions.refresh())
        assertEquals(CondState.NONE, rig.repo.conditions.state.first())
    }

    @Test fun `the choice goes straight to the server, and the tasks are fetched again for the phone's place alerts`() = runBlocking {
        val rig = rig()
        rig.repo.conditions.refresh()
        rig.transport.clear()
        assertTrue(rig.repo.conditions.setAll("b", true) is Online.Ok)
        assertEquals("""{"all":true}""", rig.transport.requests.first { it.method == "PUT" }.body)
        assertEquals(setOf("a", "b"), rig.repo.conditions.state.first().all)
        assertTrue(rig.transport.lines().any { it.startsWith("GET /api/tasks") })
        assertTrue(rig.repo.conditions.setAll("b", false) is Online.Ok)
        assertEquals(setOf("a"), rig.repo.conditions.state.first().all)
        // Setting it drops what the server remembered for the task.
        rig.repo.conditions.setAll("b", true)
        assertEquals(Online.Refused("err.condall_one_kind", "one kind"), rig.repo.conditions.setAll("a", false))
        assertTrue(rig.repo.conditions.state.first().held.containsKey("a"))
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.conditions.setAll("b", false))
        assertEquals(setOf("a", "b"), rig.repo.conditions.state.first().all)
    }

    @Test fun `the day reset comes from the settings, four o'clock without one`() = runBlocking {
        val rig = rig()
        assertEquals(LocalTime.of(4, 0), rig.repo.conditions.dayReset.first())
    }

    @Test fun `what the panel needs for one task`() {
        val state = CondState(loaded = true, all = setOf("a", "b"), held = mapOf("a" to Held("Sam comes home", null, null, false)), app = false, appBoth = true)
        val withTrigger = task("a", time).asTask()
        val view = CondRules.view(state, withTrigger, owner = true, done = false, trigger = true)!!
        assertEquals(CondView(Combo.HA, all = true, blocked = false, held = state.held["a"]), view)
        assertEquals("held", CondRules.heldKey(view))
        // Time + place: the phone decides, and no phone has an app that knows it.
        val withPlace = task("b", time, "location" to place).asTask()
        assertEquals(CondView(Combo.PLACE, all = true, blocked = true, held = null), CondRules.view(state, withPlace, owner = true, done = false, trigger = false))
        assertEquals(CondView(Combo.BOTH, all = true, blocked = false, held = null), CondRules.view(state, withPlace, owner = true, done = false, trigger = true))
        // Nothing to choose: someone else's task, a completed one, a subtask, one kind of condition.
        assertNull(CondRules.view(state, withPlace, owner = false, done = false, trigger = true))
        assertNull(CondRules.view(state, withPlace, owner = true, done = true, trigger = true))
        assertNull(CondRules.view(state, task("b", time, "location" to place, "parent_id" to str("p")).asTask(), owner = true, done = false, trigger = true))
        assertNull(CondRules.view(state, task("c", time).asTask(), owner = true, done = false, trigger = false))
        // A trigger remembered for an earlier round of a repeating task does not count.
        val repeat = TickJson.parseToJsonElement("""{"rule":"FREQ=DAILY","start":"2030-01-01T08:00:00.000Z","at":"2030-01-08T08:00:00.000Z"}""")
        assertNull(CondRules.view(state, task("a", time, "repeat" to repeat).asTask(), owner = true, done = false, trigger = true)!!.held)
        val now = CondView(Combo.BOTH, all = true, blocked = false, held = Held("x", null, null, now = true))
        assertEquals("held_now_place", CondRules.heldKey(now))
        assertNull(CondRules.heldKey(now.copy(held = null)))
    }

    @Test fun `which sentence says what will happen`() {
        assertEquals("sum_all_arrive", CondRules.summaryKey(Combo.PLACE, all = true, exit = false, time = true))
        assertEquals("sum_each_leave", CondRules.summaryKey(Combo.PLACE, all = false, exit = true, time = true))
        assertEquals("sum_all_ha", CondRules.summaryKey(Combo.HA, all = true, exit = false, time = true))
        assertEquals("sum_each_ha", CondRules.summaryKey(Combo.HA, all = false, exit = true, time = true))
        assertEquals("sum_all_both_leave", CondRules.summaryKey(Combo.BOTH, all = true, exit = true, time = true))
        assertEquals("sum_each_both_arrive_any", CondRules.summaryKey(Combo.BOTH, all = false, exit = false, time = false))
    }

    // ---------- the chain (test/condall-chain.test.ts) ----------

    private val panel = listOf("when", "addcal", "repeat", "place", "hatrigger", "list")

    @Test fun `time and place - the word above the place, the sentence under it, the rest below`() {
        val c = CondRules.chain(panel, on = setOf("when", "place"), kind = Combo.PLACE)!!
        assertEquals(listOf("when", "place", CondRules.SUMMARY, "addcal", "repeat", "hatrigger", "list"), c.order)
        assertEquals(setOf("place"), c.linked)
    }

    @Test fun `time and trigger - the empty place line moves below`() {
        val c = CondRules.chain(panel, on = setOf("when", "hatrigger", "repeat"), kind = Combo.HA)!!
        assertEquals(listOf("when", "hatrigger", CondRules.SUMMARY, "addcal", "repeat", "place", "list"), c.order)
        assertEquals(setOf("hatrigger"), c.linked)
    }

    @Test fun `all three - two words, always the same`() {
        val c = CondRules.chain(panel, on = setOf("when", "place", "hatrigger"), kind = Combo.BOTH)!!
        assertEquals(listOf("when", "place", "hatrigger", CondRules.SUMMARY, "addcal", "repeat", "list"), c.order)
        assertEquals(setOf("place", "hatrigger"), c.linked)
    }

    @Test fun `place and trigger without a time - no word above the first, and the empty time moves below`() {
        val c = CondRules.chain(panel, on = setOf("place", "hatrigger"), kind = Combo.BOTH)!!
        assertEquals(listOf("place", "hatrigger", CondRules.SUMMARY, "when", "addcal", "repeat", "list"), c.order)
        assertEquals(setOf("hatrigger"), c.linked)
    }

    @Test fun `no chain when a line is missing or there is nothing to tie`() {
        // No trigger line on the screen (the feature is off): leave the timeline as it is.
        assertNull(CondRules.chain(listOf("when", "place", "list"), on = setOf("when"), kind = Combo.HA))
        assertNull(CondRules.chain(panel, on = setOf("place"), kind = Combo.PLACE))
        assertNull(CondRules.chain(listOf("place", "list"), on = setOf("place"), kind = Combo.BOTH))
    }
}
