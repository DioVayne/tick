package nl.detussenpartij.tick.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.BuildFlags
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.aimanager.AiManagerFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.logic.AiSort
import nl.detussenpartij.tick.screenshots.AiServer
import nl.detussenpartij.tick.screenshots.AiTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.time.Instant

/**
 * Split with AI (`makesmaller`), Tidy up with AI (`aimanager`) and the page "AI features", in the whole app against a
 * server that makes the answers of the AI up ([AiServer]): that they work, that nothing is lost by a rotation, a slow
 * answer, closing or another login, what is said when it does not work, and what is asked of the AI and when.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiFlowTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private fun detail(id: String) = Screen.Destination(Dest.TASK, id)
    private val tidy = Screen.Destination(ManagerFeature.DEST)
    private fun round(kind: AiSort.Kind) = Screen.Destination(AiManagerFeature.ROUND, kind.name)
    private fun toast(): String? = ShadowToast.getTextOfLatestToast()

    @Before fun fresh() = ShadowToast.reset()

    private fun app(ai: AiTick, vararg over: Screen, lang: String = "en", features: FeatureRegistry = ai.tick.features, act: AppStage.(BackStack) -> Unit) {
        runBlocking { features.setServerConfig(ai.tick.repo.serverConfig.first()) }
        val stack = BackStack(listOf<Screen>(tasks) + over)
        appStage(ai.tick, lang, features = features, dialogs = true, content = { Shell(features, stack) }) { act(stack) }
    }

    private fun AiTick.open(): List<Task> = runBlocking { tick.repo.openTasks.first() }
    private fun AiTick.find(id: String): Task? = open().firstOrNull { it.id == id }
    private fun AiTick.kids(id: String): List<String> = open().filter { it.parentId == id }.sortedBy { it.position }.map { it.title }

    private val split = "POST /api/makesmaller/tasks/"
    private fun split(r: HttpRequest) = "/api/makesmaller/" in r.url
    private val step1 = "Write down the names of the guests"

    /** Old tasks: "birthday" takes long, "shopping" a moment, and nobody knows what "parcel" is. */
    private fun old(more: AiServer.() -> Unit = {}): AiServer.() -> Unit = {
        lengths["birthday"] = 120 to "ai"
        lengths["shopping"] = 10 to "ai"
        unclear += "parcel"
        more()
    }

    @Test fun `a round of one kind has the title bar of the page, and no bottom bar while there is a card`() = app(AiTick(setup = old()), tidy, round(AiSort.Kind.SMALL)) {
        assertTrue("the card: ${all()}", has(s(R.string.aim_now)))
        assertTrue("the name of the page: ${all()}", isHeading(s(R.string.aim_title)) && canTap(s(R.string.set_title)) && canTap(s(R.string.ui_theme_dark)))
        assertFalse(canTap(s(R.string.bb_more)) || has(s(R.string.nat_back)))
        click(s(R.string.aim_now))
        assertTrue("busy with it: the bar is back, as in the web app: ${all()}", canTap(s(R.string.bb_more)))
    }

    // ---------- Split with AI ----------

    @Test fun `splitting - the steps can be changed and left out, and are added in their order`() {
        val ai = AiTick()
        app(ai, detail("call")) {
            assertEquals("nothing is asked by opening a task", emptyList<String>(), ai.ai.paid())
            click(s(R.string.smaller_button))
            assertEquals(listOf(split + "call"), ai.ai.paid())
            assertTrue(all().toString(), has(s(R.string.smaller_preview)) && has(s(R.string.smaller_intro)))
            assertEquals("nothing is added yet", emptyList<String>(), ai.kids("call"))
            assertFalse("plenty left, so nothing is said of it", all().any { "%" in it })
            type(s(R.string.smaller_step, "2"), "Choose a big cake")
            click(s(R.string.smaller_keep) + ": " + s(R.string.smaller_step, "3"))
            turn(891)
            assertEquals("Choose a big cake", text(s(R.string.smaller_step, "2")))
            click(s(R.string.smaller_add))
            assertEquals(listOf(step1, "Choose a big cake", "Send the invitations"), ai.kids("call"))
            assertEquals(s(R.string.smaller_added, "3"), toast())
            assertFalse(has(s(R.string.smaller_preview)))
            assertTrue("in the panel: ${all()}", has("Choose a big cake"))
        }
        assertEquals("asked once", 1, ai.ai.paid().size)
    }

    @Test fun `splitting - with every step left out there is nothing to add, Cancel throws them away`() {
        val ai = AiTick { steps = listOf("One", "Two"); used = 88_000 }
        app(ai, detail("call")) {
            click(s(R.string.smaller_button))
            assertTrue(all().toString(), has(s(R.string.ai_left_pct, "12")))
            for (n in 1..2) click(s(R.string.smaller_keep) + ": " + s(R.string.smaller_step, "$n"))
            assertFalse(canClick(s(R.string.smaller_add)))
            click(s(R.string.dialog_cancel))
            assertFalse(has(s(R.string.smaller_preview)))
            click(s(R.string.smaller_button))
            assertEquals("thrown away: asked again", 2, ai.ai.paid().size)
        }
        assertEquals(emptyList<String>(), ai.kids("call"))
    }

    @Test fun `splitting - going back keeps the steps as they were, and asks nothing the next time`() {
        val ai = AiTick()
        app(ai, detail("call")) { stack ->
            click(s(R.string.smaller_button))
            type(s(R.string.smaller_step, "1"), "My own first step")
            back()
            assertFalse(has(s(R.string.smaller_preview)))
            back()
            stack.open(Dest.TASK, "call")
            settle()
            click(s(R.string.smaller_button))
            assertEquals("My own first step", text(s(R.string.smaller_step, "1")))
            assertEquals(1, ai.ai.paid().size)
            // For another title they are no use.
            back()
            runBlocking { ai.tick.repo.editTask("call") { put("title", "Call Alex") } }
            settle()
            click(s(R.string.smaller_button))
            assertEquals(2, ai.ai.paid().size)
            assertEquals(step1, text(s(R.string.smaller_step, "1")))
        }
    }

    @Test fun `splitting - a slow answer survives a rotation, and asks once`() {
        val ai = AiTick()
        app(ai, detail("call")) {
            val gate = ai.tick.slow(::split)
            click(s(R.string.smaller_button))
            gate.arrived()
            settle()
            assertTrue(has(s(R.string.smaller_working)) && has(s(R.string.smaller_working_text)))
            turn(891)
            assertTrue("still busy: ${all()}", has(s(R.string.smaller_working)))
            gate.release()
            until("the steps") { has(s(R.string.smaller_preview)) }
            assertEquals(1, ai.ai.paid().size)
        }
    }

    @Test fun `splitting - an answer that comes after closing waits with its own task, never with another`() {
        val ai = AiTick()
        app(ai, detail("call")) { stack ->
            val gate = ai.tick.slow(::split)
            click(s(R.string.smaller_button))
            gate.arrived()
            settle()
            click(s(R.string.dialog_cancel))
            back()
            stack.open(Dest.TASK, "passport")
            settle()
            gate.release()
            until("the steps") { "call" in ai.tick.repo.ai.splits.value }
            assertFalse("nothing opens over another task", has(s(R.string.smaller_preview)))
            assertNull(toast())
            assertEquals(emptyList<String>(), ai.kids("passport"))
            back()
            stack.open(Dest.TASK, "call")
            settle()
            click(s(R.string.smaller_button))
            assertTrue(has(s(R.string.smaller_preview)))
            assertEquals(1, ai.ai.paid().size)
        }
    }

    @Test fun `splitting - an answer for who was logged in before is nobody's`() {
        val ai = AiTick()
        app(ai, detail("call")) {
            val gate = ai.tick.slow(::split)
            click(s(R.string.smaller_button))
            gate.arrived()
            settle()
            runBlocking { ai.tick.repo.logout(99) }
            gate.release()
            rest(300)
            assertTrue(ai.tick.repo.ai.splits.value.isEmpty())
            assertNull(toast())
            assertFalse(has(s(R.string.smaller_preview)))
        }
    }

    @Test fun `splitting - what is said without a connection, at the limit, after an error and without steps`() {
        val ai = AiTick()
        app(ai, detail("call")) {
            ai.tick.server.offline = true
            click(s(R.string.smaller_button))
            assertEquals(s(R.string.smaller_offline), toast())
            assertFalse(has(s(R.string.smaller_working)))
            ai.tick.server.offline = false
            for ((key, says) in listOf("err.ai_limit" to R.string.err_ai_limit, "err.ai_quota" to R.string.err_ai_quota, "err.ai_failed" to R.string.err_ai_failed)) {
                ai.ai.trouble = key
                click(s(R.string.smaller_button))
                assertEquals(s(says), toast())
                assertFalse(has(s(R.string.smaller_working)))
            }
            ai.ai.trouble = null
            ai.ai.steps = emptyList()
            click(s(R.string.smaller_button))
            assertTrue(all().toString(), has(s(R.string.smaller_none)))
            assertFalse(has(s(R.string.smaller_add)))
            click(s(R.string.dialog_cancel))
            assertFalse(has(s(R.string.smaller_none)))
        }
        assertEquals(emptyList<String>(), ai.kids("call"))
    }

    @Test fun `splitting is not offered for a subtask, a done task, without the server's word or with its switch off`() {
        for (id in listOf("room", "dentist")) app(AiTick(), detail(id)) { assertFalse(id, has(s(R.string.smaller_button))) }
        app(AiTick { flags = setOf("aiDuration") }, detail("call")) { assertFalse(has(s(R.string.smaller_button))) }
        val off = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches(setOf("makesmaller")))
        app(AiTick(), detail("call"), features = off) { assertFalse(has(s(R.string.smaller_button))) }
    }

    // ---------- Tidy up with AI ----------

    @Test fun `tidy up asks what there is room for, with how many there are of each kind`() {
        val ai = AiTick(setup = old { })
        app(ai, tidy) {
            assertTrue(all().toString(), has(s(R.string.aim_ask_title)) && has(s(R.string.aim_title)))
            assertTrue(all().toString(), all().any { it.startsWith(s(R.string.aim_c_small)) && it.endsWith("1") })
            assertTrue(has(s(R.string.aim_c_big_sub)) && has(s(R.string.aim_c_unclear_sub)) && has(s(R.string.aim_sorted_note)))
            assertFalse("the ordinary page", has(s(R.string.mgr_start)))
            assertFalse(has(s(R.string.mgr_new_days)))
            click(s(R.string.aim_settings))
            assertTrue(has(s(R.string.mgr_lists)) && has(s(R.string.mgr_new_days)) && has(s(R.string.aim_settings_intro)))
            assertFalse("no number per list", all().any { it.endsWith(" old") })
            click(s(R.string.aim_all))
            assertTrue("the ordinary round", has(s(R.string.mgr_progress, "1", "3")))
        }
        assertEquals("everything has its place already: nothing asked of the AI", emptyList<String>(), ai.ai.paid())
    }

    @Test fun `tidy up sorts what has no place yet, a portion at a time, while it is open`() {
        val ai = AiTick { portions += mapOf("birthday" to 120); portions += mapOf("shopping" to 10) }
        app(ai) { stack ->
            assertEquals("not before Tidy up is open", emptyList<String>(), ai.ai.asked.toList())
            val gate = ai.tick.slow { it.url.endsWith("/api/aimanager/sort") }
            stack.open(ManagerFeature.DEST, null)
            settle()
            gate.arrived()
            until("the big button") { has(s(R.string.aim_start)) }
            assertTrue(all().toString(), has(s(R.string.aim_sorting)))
            gate.release()
            gate.arrived()
            until("the first kind") { has(s(R.string.aim_c_big_sub)) }
            gate.release()
            until("the question") { has(s(R.string.aim_ask_title)) }
            assertEquals(2, ai.ai.paid().size)
            assertEquals(10 to "ai", ai.find("shopping")!!.let { it.durationMin to it.durationSource })
        }
    }

    @Test fun `tidy up without a connection, at the limit and with nothing to do`() {
        val offline = AiTick(setup = old())
        offline.tick.server.offline = true
        app(offline, tidy) {
            assertTrue("what the phone knows is enough: ${all()}", has(s(R.string.aim_c_small_sub)))
            click(s(R.string.aim_all))
            assertTrue(has(s(R.string.mgr_progress, "1", "3")))
            assertNull(toast())
        }
        app(AiTick(setup = old { trouble = "err.ai_limit"; portions += mapOf("birthday" to 1) }), tidy) {
            assertTrue(all().toString(), has(s(R.string.aim_rest)) && has(s(R.string.aim_ask_title)))
        }
        val none = AiTick(setup = old())
        none.plan.created.clear()
        runBlocking { none.tick.repo.refresh() }
        app(none, tidy) { assertTrue(all().toString(), has(s(R.string.aim_empty))) }
    }

    @Test fun `a small job - do it now, tick it, and take it back`() {
        val ai = AiTick(setup = old())
        app(ai, tidy, round(AiSort.Kind.SMALL)) { stack ->
            assertTrue(all().toString(), has(s(R.string.aim_label_small)) && has("Weekly shopping") && has("Not looked at for 7 weeks"))
            assertFalse(has(s(R.string.mgr_top)))
            click(s(R.string.aim_now))
            turn(891)
            assertTrue(has(s(R.string.aim_busy)) && has(s(R.string.aim_calm)))
            click(s(R.string.aim_done))
            assertNull(ai.find("shopping"))
            assertTrue(all().toString(), has(s(R.string.aim_out_small)))
            click("Undo: Weekly shopping")
            assertNotNull(ai.find("shopping"))
            click(s(R.string.aim_choose_other))
            assertEquals(tidy, stack.current)
            assertTrue(has(s(R.string.aim_ask_title)))
        }
    }

    @Test fun `a small job - later after all, and leaving it, set it aside`() {
        for (choice in listOf(R.string.aim_later, R.string.mgr_keep)) {
            val ai = AiTick(setup = old())
            app(ai, tidy, round(AiSort.Kind.SMALL)) { stack ->
                if (choice == R.string.aim_later) click(s(R.string.aim_now))
                click(s(choice))
                assertNotNull(ai.find("shopping"))
                assertTrue(ai.plan.reviewed.keys.toString(), "shopping" in ai.plan.reviewed)
                click(s(R.string.aim_enough))
                assertEquals("Tidy up closes", tasks, stack.current)
            }
        }
    }

    @Test fun `a big task - steps, the first at once, and the rest in the task`() {
        val ai = AiTick(setup = old())
        app(ai, tidy, round(AiSort.Kind.BIG)) {
            assertEquals("only after a tap", emptyList<String>(), ai.ai.paid())
            click(s(R.string.aim_split))
            assertTrue(all().toString(), has(s(R.string.aim_split_ask)) && has(s(R.string.aim_first_step)))
            type(s(R.string.smaller_step, "1"), "Ask Sam who comes")
            click(s(R.string.smaller_keep) + ": " + s(R.string.smaller_step, "4"))
            turn(891)
            assertEquals("Ask Sam who comes", text(s(R.string.smaller_step, "1")))
            click(s(R.string.aim_add_do))
            until("the first step") { has(s(R.string.aim_busy)) }
            assertTrue(has("Ask Sam who comes"))
            assertEquals(listOf("Ask Sam who comes", "Choose a cake", "Order the cake"), ai.kids("birthday"))
            click(s(R.string.aim_done))
            assertEquals("the task itself stays", listOf("Choose a cake", "Order the cake"), ai.kids("birthday"))
            assertTrue("birthday" in ai.plan.reviewed)
            assertTrue(has(s(R.string.aim_out_big)))
        }
        assertEquals(1, ai.ai.paid().size)
    }

    @Test fun `a big task - only adding, thinking again and no steps at all`() {
        val ai = AiTick(setup = old { steps = emptyList() })
        app(ai, tidy, round(AiSort.Kind.BIG)) {
            click(s(R.string.aim_split))
            assertTrue(all().toString(), has(s(R.string.aim_split_none)) && canClick(s(R.string.mgr_keep)))
            ai.ai.steps = listOf("One", "Two")
            click(s(R.string.aim_again))
            assertTrue(has(s(R.string.aim_split_ask)))
            ai.ai.trouble = "err.ai_failed"
            click(s(R.string.aim_again))
            assertEquals(s(R.string.err_ai_failed), toast())
            // What there was is not lost by it.
            val asked = ai.ai.paid().size
            click(s(R.string.aim_split))
            assertEquals("One", text(s(R.string.smaller_step, "1")))
            assertEquals(asked, ai.ai.paid().size)
            click(s(R.string.aim_add_only))
            assertEquals(listOf("One", "Two"), ai.kids("birthday"))
            assertTrue("birthday" in ai.plan.reviewed)
        }
    }

    @Test fun `a big task - steps that come after another choice stay with their own task`() {
        val ai = AiTick(setup = old { lengths["shopping"] = 90 to "ai" })
        app(ai, tidy, round(AiSort.Kind.BIG)) {
            val gate = ai.tick.slow(::split)
            click(s(R.string.aim_split))
            gate.arrived()
            settle()
            assertTrue(all().toString(), has(s(R.string.aim_thinking)) && !canClick(s(R.string.aim_thinking)))
            click(s(R.string.mgr_keep))
            assertTrue(has("Weekly shopping"))
            gate.release()
            until("the steps") { "birthday" in ai.tick.repo.ai.splits.value }
            assertTrue("the card of the other task: ${all()}", has("Weekly shopping") && has(s(R.string.aim_split)))
            assertFalse(has(s(R.string.aim_split_ask)))
        }
    }

    @Test fun `a big task - when the budget is used up it says so, without a message, and the choices stay`() {
        val ai = AiTick(setup = old())
        app(ai, tidy, round(AiSort.Kind.BIG)) {
            ai.ai.trouble = "err.ai_quota"
            click(s(R.string.aim_split))
            assertNull(toast())
            assertTrue(all().toString(), has(s(R.string.aim_big_rest)) && has(s(R.string.aim_rest)) && canClick(s(R.string.mgr_plan)))
        }
        val off = AiTick(setup = old())
        app(off, tidy, round(AiSort.Kind.BIG)) {
            off.tick.server.offline = true
            click(s(R.string.aim_split))
            assertEquals(s(R.string.aim_offline), toast())
            assertTrue(canClick(s(R.string.aim_split)))
        }
    }

    @Test fun `Schedule in a round per kind opens the week grid, and a tap goes on to the next card`() {
        val ai = AiTick(setup = old { lengths["shopping"] = 90 to "ai" })
        app(ai, tidy, round(AiSort.Kind.BIG)) {
            click(s(R.string.mgr_plan))
            assertTrue(all().toString(), canClick(s(R.string.apick_other)))
            click("tomorrow 12:00")
            assertFalse(canClick(s(R.string.apick_other)))
            assertEquals(Instant.parse("2030-01-10T11:00:00Z"), ai.find("birthday")!!.remindAt)
            assertTrue(all().toString(), has("Weekly shopping"))
        }
    }

    @Test fun `an unclear task - a title of the AI or your own, then the ordinary choices`() {
        val ai = AiTick(setup = old())
        app(ai, tidy, round(AiSort.Kind.UNCLEAR)) {
            assertEquals(listOf("POST /api/aimanager/tasks/parcel/titles"), ai.ai.paid())
            assertTrue(all().toString(), has(s(R.string.aim_label_unclear)) && has("Order a cake for Sam") && has(s(R.string.aim_after)))
            assertFalse("not before it is clear", has(s(R.string.mgr_plan)))
            click("Order a cake for Sam")
            assertEquals("Order a cake for Sam", text(s(R.string.aim_own)))
            type(s(R.string.aim_own), "Order a cake for Sam and Alex")
            turn(891)
            assertEquals("Order a cake for Sam and Alex", text(s(R.string.aim_own)))
            click(s(R.string.aim_take))
            assertEquals("Order a cake for Sam and Alex", ai.find("parcel")!!.title)
            assertTrue("DELETE /api/aimanager/unclear/parcel" in ai.ai.asked)
            assertTrue(all().toString(), canClick(s(R.string.mgr_plan)) && canClick(s(R.string.mgr_top)))
            click(s(R.string.mgr_keep))
            assertTrue(has(s(R.string.aim_out_unclear)))
        }
        assertEquals("asked once", 1, ai.ai.paid().size)
    }

    /** The system stopped the app in the middle: the round comes back without the page before it ever being drawn. */
    @Test fun `an unclear task - the round goes on after a restart, and knows which are next`() {
        val ai = AiTick(setup = old { unclear += "shopping"; lengths["shopping"] = 30 to "ai" })
        app(ai, tidy, round(AiSort.Kind.UNCLEAR)) {
            assertTrue("asked without the AI", "GET /api/aimanager" in ai.ai.asked)
            repeat(2) {
                click(s(R.string.aim_keep_title))
                click(s(R.string.mgr_keep))
            }
            assertTrue(all().toString(), has(s(R.string.aim_out_unclear)))
            assertEquals(setOf("parcel", "shopping"), ai.plan.reviewed.keys.toSet())
        }
    }

    @Test fun `an unclear task - typing while the AI thinks, no ideas, and leaving the title`() {
        val ai = AiTick(setup = old())
        val gate = ai.tick.slow { it.url.endsWith("/titles") }
        app(ai, tidy, round(AiSort.Kind.UNCLEAR)) {
            gate.arrived()
            until("thinking") { has(s(R.string.aim_thinking)) }
            type(s(R.string.aim_own), "Fetch it")
            gate.release()
            until("the ideas") { has("Order a cake for Sam") }
            assertEquals("Fetch it", text(s(R.string.aim_own)))
            click(s(R.string.aim_keep_title))
            assertEquals("Pick up the parcel", ai.find("parcel")!!.title)
            assertTrue(canClick(s(R.string.mgr_plan)))
        }
        app(AiTick(setup = old { titles = emptyList() }), tidy, round(AiSort.Kind.UNCLEAR)) { assertTrue(all().toString(), has(s(R.string.aim_ideas_none))) }
        val failed = AiTick(setup = old { trouble = "err.ai_failed" })
        app(failed, tidy, round(AiSort.Kind.UNCLEAR)) {
            assertEquals(s(R.string.err_ai_failed), toast())
            assertTrue(has(s(R.string.aim_ideas_none)) && canClick(s(R.string.aim_take)))
        }
    }

    @Test fun `deleting in a round can be taken back, and a task that went away elsewhere is passed over`() {
        val ai = AiTick(setup = old { lengths["birthday"] = 10 to "ai" })
        app(ai, tidy, round(AiSort.Kind.SMALL)) {
            val first = if (has("Weekly shopping")) "shopping" else "birthday"
            click(s(R.string.aim_drop))
            assertNull(ai.find(first))
            val second = if (first == "shopping") "birthday" else "shopping"
            assertTrue(all().toString(), has(ai.find(second)!!.title))
            runBlocking { ai.tick.repo.setDone(second) }
            settle()
            assertTrue("one was handled: ${all()}", has(s(R.string.aim_out_small)))
        }
    }

    @Test fun `tidy up is the ordinary one without the server's word, or with its switch off`() {
        app(AiTick { flags = setOf("makeSmaller", "aiDuration") }, tidy) {
            assertTrue(all().toString(), has(s(R.string.mgr_start)) && !has(s(R.string.aim_intro)))
            // As the web app: only with the AI is the page called Tidy up and are the days and lists folded.
            assertTrue(all().toString(), has(s(R.string.mgr_title)) && has(s(R.string.mgr_new_days)) && !has(s(R.string.aim_settings)))
        }
        val ai = AiTick(setup = old())
        val off = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches(setOf("aimanager")))
        app(ai, tidy, features = off) {
            assertTrue(all().toString(), has(s(R.string.mgr_start)) && !has(s(R.string.aim_intro)))
            // As the web app: only with the AI is the page called Tidy up and are the days and lists folded.
            assertTrue(all().toString(), has(s(R.string.mgr_title)) && has(s(R.string.mgr_new_days)) && !has(s(R.string.aim_settings)))
        }
        assertEquals("nothing is asked for it", emptyList<String>(), ai.ai.asked.toList())
    }

    // ---------- Settings ----------

    @Test fun `the page AI features has a switch for each, that works at once, and the budget of today`() {
        for (lang in listOf("en", "nl")) {
            val ai = AiTick(lang)
            app(ai, Screen.Destination(Dest.SETTINGS, "ai"), lang = lang) { stack ->
                val names = listOf(R.string.ai_f_smaller, R.string.ai_f_duration, R.string.ai_f_manager).map { s(it) }
                for (name in names) assertTrue("$name: ${all()}", switchedOn(name) == true)
                assertTrue(all().toString(), has(if (lang == "nl") "62.400 van 100.000 tokens vandaag" else "62,400 of 100,000 tokens today"))
                assertTrue(all().toString(), all().any { "00:00" in it })
                click(names[1])
                assertFalse(ai.tick.features.isEnabled("aiduration"))
                assertTrue("still there, to put it on again", switchedOn(names[1]) == false)
                stack.open(Dest.TASK, "call")
                settle()
                assertFalse(has("5 min"))
            }
            assertEquals("looking costs nothing", emptyList<String>(), ai.ai.paid())
        }
    }

    @Test fun `the page AI features without a connection, and when all is used`() {
        val off = AiTick()
        off.tick.server.offline = true
        app(off, Screen.Destination(Dest.SETTINGS, "ai")) { assertTrue(all().toString(), has(s(R.string.ai_usage_offline))) }
        app(AiTick { used = 100_000 }, Screen.Destination(Dest.SETTINGS, "ai")) { assertTrue(all().toString(), all().any { it.startsWith(s(R.string.ai_used_up)) }) }
    }

    @Test fun `nothing of the AI on a Tick without it, also in the Google Play build`() {
        for (flags in listOf(BuildFlags(playStore = false), FeatureList.buildFlags(playStore = true))) {
            val ai = AiTick { this.flags = emptySet() }
            val features = FeatureRegistry(FeatureList.all, flags, MemoryUserSwitches())
            app(ai, detail("call"), features = features) {
                for (id in listOf("ai", "makesmaller", "aiduration", "aimanager")) assertFalse(id, features.isEnabled(id))
                assertFalse(all().any { "AI" in it })
            }
            assertEquals(emptyList<String>(), ai.ai.asked.toList())
        }
    }
}
