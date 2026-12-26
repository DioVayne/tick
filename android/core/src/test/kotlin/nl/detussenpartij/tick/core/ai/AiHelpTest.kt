package nl.detussenpartij.tick.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.testing.Gate
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The help of the AI ([AiHelp]), against a server that makes the answers up. */
class AiHelpTest {
    private fun rig(vararg tasks: kotlinx.serialization.json.JsonObject = arrayOf(task("a", "title" to str("Party"))), io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Unconfined) =
        Rig(io = io).also {
            it.server.put(*tasks)
            runBlocking { it.repo.refresh() }
            it.transport.clear()
        }

    private fun Rig.paid() = transport.lines().filter { it.startsWith("POST /api/makesmaller") || it.startsWith("POST /api/aimanager") }

    @Test fun `steps come with their task and change nothing in it`() = runBlocking {
        val rig = rig()
        assertEquals(Online.Ok(2), rig.repo.ai.split("a"))
        val split = rig.repo.ai.splits.value.getValue("a")
        assertEquals(listOf("First", "Second"), split.chosen)
        assertEquals("Party", split.title)
        assertNull("there is plenty left", split.left)
        assertEquals(listOf("POST /api/makesmaller/tasks/a"), rig.transport.lines())
        assertEquals(1, rig.server.tasks.size)
        rig.repo.ai.keepSplit("a", split.copy(steps = listOf(SplitStep(" First, but other "), SplitStep("Second", on = false), SplitStep("  "))))
        assertEquals(listOf("First, but other"), rig.repo.ai.splits.value.getValue("a").chosen)
        rig.repo.ai.keepSplit("a", null)
        assertTrue(rig.repo.ai.splits.value.isEmpty())
    }

    @Test fun `little left of the budget is said, and what is no text is left out`() = runBlocking {
        val rig = rig()
        rig.server.intercept = { r -> if (r.method == "POST") json("""{"steps":["First",3,null,"  ","Last"],"left":12400,"budget":100000}""") else null }
        rig.repo.ai.split("a")
        val split = rig.repo.ai.splits.value.getValue("a")
        assertEquals(listOf("First", "Last"), split.steps.map { it.text })
        assertEquals(12, split.left)
        rig.server.intercept = { r -> if (r.method == "POST") json("""{"steps":"no"}""") else null }
        assertEquals("nothing useful is an answer too", Online.Ok(0), rig.repo.ai.split("a"))
        assertEquals(emptyList<SplitStep>(), rig.repo.ai.splits.value.getValue("a").steps)
    }

    /** The server reads the task itself, so what was typed here must be there first. */
    @Test fun `what this phone changed in the task goes to the server before the AI is asked`() = runBlocking {
        val rig = rig()
        rig.server.offline = true
        rig.repo.editTask("a") { put("title", "Other") }
        rig.server.offline = false
        rig.transport.clear()
        rig.repo.ai.split("a")
        val lines = rig.transport.lines()
        assertTrue(lines.toString(), lines.indexOf("PATCH /api/tasks/a") in 0 until lines.indexOf("POST /api/makesmaller/tasks/a"))
        assertEquals("Other", rig.repo.ai.splits.value.getValue("a").title)
    }

    @Test fun `without a connection nothing is asked and nothing is lost`() = runBlocking {
        val rig = rig()
        rig.repo.ai.split("a")
        val before = rig.repo.ai.splits.value
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.ai.split("a"))
        assertEquals(Online.Offline, rig.repo.ai.titles("a"))
        assertEquals(Online.Offline, rig.repo.ai.loadUsage())
        rig.repo.ai.sort()
        assertNull(rig.repo.ai.sorting.value)
        assertEquals("the steps of before are still there", before, rig.repo.ai.splits.value)
    }

    @Test fun `a budget that is used up lets the AI rest, another error does not`() = runBlocking {
        for ((key, rests) in listOf("err.ai_limit" to true, "err.ai_quota" to true, "err.ai_failed" to false, "err.smaller_done" to false)) {
            val rig = rig()
            rig.server.intercept = { r -> if (r.method == "POST") refusal(429, key) else null }
            assertEquals(key, (rig.repo.ai.split("a") as Online.Refused).key)
            assertEquals(key, rests, rig.repo.ai.sorting.value?.rest == true)
            assertTrue(rig.repo.ai.splits.value.isEmpty())
        }
    }

    @Test fun `titles keep what was typed while the AI was thinking`() = runBlocking {
        val rig = rig()
        rig.repo.ai.keepIdeas("a", TitleIdeas("Party", emptyList(), own = "Buy balloons"))
        rig.server.intercept = { r -> if (r.method == "POST") json("""{"titles":["1","2","3","4"]}""") else null }
        rig.repo.ai.titles("a")
        assertEquals(TitleIdeas("Party", listOf("1", "2", "3"), own = "Buy balloons"), rig.repo.ai.ideas.value["a"])
    }

    /** `load` in public/aimanager.js. */
    @Test fun `sorting goes on a portion at a time until all have their place`() = runBlocking {
        val rig = rig(*Array(5) { task("t$it") }, task("mine", "duration_min" to num(120), "duration_source" to str("user")))
        var left = 5
        fun state(durations: String = "") = json("""{"unclear":["t0"],"durations":{$durations},"progress":{"total":6,"done":${6 - left},"left":$left},"rest":false}""")
        rig.server.intercept = { r ->
            when (r.line()) {
                "GET /api/aimanager" -> state()
                "POST /api/aimanager/sort" -> {
                    left = (left - 2).coerceAtLeast(0)
                    state(""""t$left":{"min":10,"source":"ai"},"mine":{"min":5,"source":"ai"},"nobody":{"min":5,"source":"ai"}""")
                }
                else -> null
            }
        }
        rig.repo.ai.sort()
        assertEquals(3, rig.paid().size)
        assertEquals(Sorting(setOf("t0"), rest = false, total = 6, done = 6, left = 0), rig.repo.ai.sorting.value)
        assertEquals(10 to "ai", rig.repo.task("t3")!!.let { it.durationMin to it.durationSource })
        assertEquals("a length chosen by hand wins", 120 to "user", rig.repo.task("mine")!!.let { it.durationMin to it.durationSource })
        assertTrue("nothing to send for it", rig.transport.lines().none { it.startsWith("PATCH") })
    }

    @Test fun `sorting stops without progress, when the AI rests, after an error and when there is nothing to do`() = runBlocking {
        val cases = listOf(
            """"left":3},"rest":false""" to 1, // the portion brings nothing
            """"left":3},"rest":true""" to 0,
            """"left":0},"rest":false""" to 0,
        )
        for ((end, asked) in cases) {
            val rig = rig()
            rig.server.intercept = { r -> if (r.line().endsWith("/api/aimanager") || r.line().endsWith("/sort")) json("""{"unclear":[],"durations":{},"progress":{"total":6,"done":3,$end}""") else null }
            rig.repo.ai.sort()
            assertEquals(end, asked, rig.paid().size)
        }
        val rig = rig()
        rig.server.intercept = { r -> if (r.line() == "POST /api/aimanager/sort") refusal(502, "err.ai_failed") else null }
        rig.repo.ai.sort()
        assertEquals(1, rig.paid().size)
        assertEquals("what was known stays", 1, rig.repo.ai.sorting.value!!.left)
    }

    @Test fun `a task that is clear now is so at once, also without a connection`() = runBlocking {
        val rig = rig()
        rig.repo.ai.look()
        assertEquals(setOf("a"), rig.repo.ai.sorting.value!!.unclear)
        rig.server.offline = true
        rig.repo.ai.clear("a")
        assertEquals(emptySet<String>(), rig.repo.ai.sorting.value!!.unclear)
    }

    @Test fun `what was used of the budget today`() = runBlocking {
        val rig = rig()
        assertEquals(Online.Ok(1), rig.repo.ai.loadUsage())
        assertEquals(AiUsage(10000.0, 100000.0, java.time.Instant.parse("2030-01-07T23:00:00Z")), rig.repo.ai.usage.value)
        rig.server.intercept = { r -> if (r.line() == "GET /api/ai/usage") json("""{"used":"x"}""") else null }
        assertTrue(rig.repo.ai.loadUsage() is Online.Refused)
    }

    /** An answer that comes after somebody else logged in is nobody's. */
    @Test fun `steps that come after logging out are gone`() = runBlocking {
        val rig = rig(io = Dispatchers.IO)
        val gate = Gate(rig) { it.line() == "POST /api/makesmaller/tasks/a" }
        val asked = async(Dispatchers.IO) { rig.repo.ai.split("a") }
        gate.await()
        rig.repo.logout(0)
        gate.open()
        asked.await()
        assertTrue(rig.repo.ai.splits.value.isEmpty())
        assertNull(rig.repo.ai.sorting.value)
    }
}
