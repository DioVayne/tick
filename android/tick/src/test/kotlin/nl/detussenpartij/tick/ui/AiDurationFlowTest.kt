package nl.detussenpartij.tick.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.AiTick
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** How long a task takes (feature `aiduration`): in its row, in its detail panel, and only where the server says so. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiDurationFlowTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    private fun app(tick: SampleTick, vararg over: Screen, lang: String = "en", features: FeatureRegistry = tick.features, act: AppStage.() -> Unit) {
        runBlocking { features.setServerConfig(tick.repo.serverConfig.first()) }
        appStage(tick, lang, features = features, content = { Shell(features, BackStack(listOf<Screen>(tasks) + over)) }, act = act)
    }

    private fun SampleTick.length(id: String) = runBlocking { repo.task(id)!!.let { it.durationMin to it.durationSource } }
    private fun AppStage.lengths() = all().filter { it.startsWith("Takes ") || it.startsWith("Duurt ") }

    @Test fun `every open task and subtask says how long it takes`() {
        app(AiTick().tick) {
            assertTrue("estimated: ${lengths()}", has("Takes ±15 min · estimated"))
            assertTrue("chosen by hand", has("Takes 1 hour"))
            assertTrue("more than an hour", has("Takes ±1.5 hours · estimated"))
            assertTrue("a subtask", has("Takes ±5 min · estimated"))
            assertTrue("nothing known: the standard half hour", has("Takes 30 min"))
        }
        app(AiTick("nl").tick, lang = "nl") {
            assertTrue(lengths().toString(), has("Duurt ±15 min · geschat") && has("Duurt 1 uur") && has("Duurt ±1,5 uur · geschat"))
        }
    }

    /** `.meta`: the time and the place, how long it takes, then the subtasks and the list. */
    @Test fun `it stands behind the time and before the subtasks and the list`() {
        app(AiTick().tick) {
            val time = place("Wed 9 Jan, 14:00")
            val length = place("Takes ±1.5 hours · estimated")
            val count = place("1/3")
            assertTrue("$time $length $count", time.right <= length.left && length.right <= count.left)
        }
    }

    @Test fun `a task that was just ticked does not say it any more, and a completed one never does`() {
        val ai = AiTick()
        app(ai.tick) {
            val before = lengths().size
            ai.tick.tick("room")
            settle()
            assertEquals(before - 1, lengths().size)
        }
        val done = AiTick { lengths["dentist"] = 20 to "ai" }
        app(done.tick, Screen.Destination(Dest.TASKS, TaskView.Done.arg)) { assertEquals(emptyList<String>(), lengths()) }
    }

    @Test fun `choosing a time works without a connection, and estimating again gives it back to the server`() {
        val ai = AiTick()
        ai.tick.server.offline = true
        app(ai.tick, Screen.Destination(Dest.TASK, "call")) {
            assertTrue(isHeading(s(R.string.dur_title).uppercase()) || has(s(R.string.dur_title).uppercase()))
            assertTrue(has("±15 min · estimated") && has(s(R.string.dur_estimated_note)))
            assertFalse("only for a time chosen by hand", has(s(R.string.dur_auto)))
            assertEquals("an estimate is not a choice", false, selected("15 min"))
            click("1 hour")
            assertEquals(60 to "user", ai.tick.length("call"))
            assertTrue(all().toString(), has(s(R.string.dur_user_note)) && selected("1 hour") == true)
            assertTrue("48 dp to tap", touchSize("5 min") >= 48f)
            click(s(R.string.dur_auto))
            assertEquals(null to null, ai.tick.length("call"))
            assertTrue(has(s(R.string.dur_default_note)))
            click("2 hours")
            // It is the phone that keeps it: turned, it is still there.
            turn(891)
            assertTrue(selected("2 hours") == true)
        }
        ai.tick.server.offline = false
        ai.tick.server.changes.clear()
        runBlocking { ai.tick.repo.refresh() }
        val sent = ai.tick.server.changes.filter { it.startsWith("PATCH /api/tasks/call") }
        assertTrue("both fields in one change: $sent", sent.isNotEmpty() && sent.all { "duration_min" in it && "duration_source" in it })
        assertEquals(120 to "user", ai.tick.length("call"))
        assertEquals("nothing was asked of the AI", emptyList<String>(), ai.ai.paid())
    }

    @Test fun `a completed task shows it without the choices, a new task has no such section`() {
        app(AiTick { lengths["dentist"] = 20 to "ai" }.tick, Screen.Destination(Dest.TASK, "dentist")) {
            assertTrue(all().toString(), has("±20 min · estimated"))
            assertFalse(has("5 min"))
        }
        app(AiTick().tick, Screen.Destination(Dest.ADD, TaskView.All.arg)) {
            type(s(R.string.ui_new_task), "Something")
            assertFalse(all().toString(), has("5 min") || has(s(R.string.dur_title).uppercase()))
        }
    }

    @Test fun `nothing of it without the server's word, or with its switch off`() {
        app(AiTick { flags = setOf("makeSmaller") }.tick, Screen.Destination(Dest.TASK, "call")) {
            assertFalse(all().toString(), has("±15 min · estimated") || has("5 min"))
        }
        val off = AiTick()
        app(off.tick, features = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches(setOf("aiduration")))) {
            assertEquals(emptyList<String>(), lengths())
        }
    }
}
