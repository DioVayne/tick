package nl.detussenpartij.tick.ui

import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalListActions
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What a card of Tidy up shows of its task, and the whole task behind it (public/taskcard.js), in the whole app: the
 * description folded and unfolded, the open subtasks and the attachments, and that the round is where it was, with
 * what was typed, when you come back. In the ordinary round and in the rounds per kind, on a phone and on a tablet.
 *
 * The cards of the ordinary round, in this order: "birthday" (nothing), "shopping" (a description and three subtasks)
 * and "parcel" (nothing).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class TidyTaskFlowTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val tidy = Screen.Destination(ManagerFeature.DEST)
    private val round = Screen.Destination(ManagerFeature.ROUND)
    private fun round(kind: AiSort.Kind) = Screen.Destination(AiManagerFeature.ROUND, kind.name)

    private fun app(ai: AiTick, at: Screen, width: Int = 411, height: Int = 891, font: Float = 1f, act: AppStage.(BackStack) -> Unit) {
        runBlocking { ai.tick.features.setServerConfig(ai.tick.repo.serverConfig.first()) }
        val stack = BackStack(listOf(tasks, tidy, at))
        appStage(ai.tick, width = width, height = height, fontScale = font, dialogs = true, content = {
            CompositionLocalProvider(LocalListActions provides ai.tick.listActions) { Shell(ai.tick.features, stack) }
        }) { act(stack) }
    }

    /** "birthday" takes long, "shopping" a moment, and nobody knows what "parcel" is. */
    private fun ai(more: AiServer.() -> Unit = {}) = AiTick {
        lengths["birthday"] = 120 to "ai"
        lengths["shopping"] = 10 to "ai"
        unclear += "parcel"
        more()
    }

    private fun AiTick.said(id: String, text: String) = apply { runBlocking { tick.repo.editTask(id) { put("description", text) } } }
    private fun AiTick.files(id: String, n: Int) = apply {
        plan.files[id] = n
        runBlocking { tick.repo.refresh() }
    }
    private fun AiTick.subs(id: String, vararg titles: String) = apply {
        runBlocking { for (title in titles) tick.repo.addTask(title, tick.task(id).list, parentId = id) }
    }
    private fun AiTick.find(id: String): Task? = runBlocking { tick.repo.openTasks.first() }.firstOrNull { it.id == id }

    private val long = "What we agreed with Sanne:\n\n- cake for twelve\n- candles\n- balloons for the hall\n\nSee [the baker](https://example.test/cakes) and call before noon.\n\n" +
        (1..12).joinToString("\n\n") { "Paragraph $it about the party, with enough words in it to fill more than one line on the screen of a phone." }

    private val more get() = s(R.string.mgr_more)
    private val less get() = s(R.string.mgr_less)
    private val whole get() = s(R.string.mgr_open_task)
    private val shut get() = s(R.string.mgr_close_task)
    private val back get() = s(R.string.mgr_back_card)
    private val described get() = s(R.string.detail_description)
    private val birthday = "Plan Sam's birthday: order the cake, send the invitations and think of a present"
    private fun card(n: Int) = s(R.string.mgr_progress, n, 3)
    private fun check(title: String) = s(R.string.render_check_named, title)

    // ---------- the description ----------

    @Test fun `a long description is folded, and unfolds in a box of its own with the buttons in view`() = app(ai().said("birthday", long), round) {
        assertTrue(all().toString(), has("candles") && has(more))
        assertEquals("folded, says a screen reader", false, unfolded(more))
        assertTrue("a finger's size", touchSize(more) >= 48f && touchSize(whole) >= 48f)
        val before = place(more).top
        click(more)
        assertEquals(true, unfolded(less))
        assertTrue("it has a name of its own: ${all()}", has(described))
        assertTrue("lower: $before, ${place(less)}", place(less).top > before + 100f)
        val high = spot(described).height
        assertEquals("36 percent of the window", 0.36f * 891f, high, 1f)
        for (button in listOf(R.string.mgr_plan, R.string.mgr_top, R.string.mgr_keep, R.string.mgr_delete)) assertTrue(s(button), place(s(button)).bottom < 891f && canTap(s(button)))
        assertTrue("the end is not in view yet", !inView((1..12).last().let { "Paragraph $it about the party, with enough words in it to fill more than one line on the screen of a phone." }))
        scroll(5000f, described)
        assertTrue(inView("Paragraph 12 about the party, with enough words in it to fill more than one line on the screen of a phone."))
        assertTrue("the card stands still", canTap(s(R.string.mgr_delete)))

        // Turned: it stays unfolded.
        turn(891)
        assertEquals(true, unfolded(less))
        turn(411)
        click(less)
        assertEquals(false, unfolded(more))
        assertEquals(before, place(more).top, 1f)
        assertFalse(has(described))
        assertTrue("and from its beginning", inView("What we agreed with Sanne:"))
    }

    @Test fun `a short description has nothing to unfold, and without one there is only the whole task`() {
        app(ai().said("birthday", "Ask **Alex** first."), round) {
            assertTrue("laid out: ${all()}", has("Ask Alex first.") && canTap(whole))
            assertFalse(has(more))
            click(s(R.string.mgr_keep))
            assertTrue(all().toString(), has(card(2)))
        }
        for (nothing in listOf("", "  \n ")) app(ai().said("birthday", nothing), round) {
            assertTrue(canTap(whole))
            assertFalse(has(more))
            assertTrue("no line either: ${all()}", all().none { "subtask" in it || "attachment" in it })
        }
    }

    @Test fun `on a wider window more of it shows`() {
        fun folded(width: Int, height: Int): Float {
            var high = 0f
            app(ai().said("birthday", long), round, width, height) { high = place(more).top - spot("What we agreed with Sanne:").top }
            return high
        }
        val phone = folded(411, 891)
        val tablet = folded(800, 1280)
        assertEquals("four lines", 4f * 22.5f, phone, 12f)
        assertEquals("six lines", 6f * 22.5f, tablet, 15f)
    }

    @Test fun `the boxes in it are for looking at only`() = app(ai().said("birthday", "- [x] cake\n- [ ] candles"), round) {
        assertTrue(all().toString(), has("cake") && has("candles"))
        assertFalse(canClick("candles"))
        assertFalse("tight enough to fit", has(more))
    }

    // ---------- the subtasks and the attachments ----------

    @Test fun `the open subtasks and the attachments - three show at once, five after a tap`() {
        app(ai().files("shopping", 2), round) {
            click(s(R.string.mgr_keep))
            val line = s(R.string.mgr_subs, 3) + " · " + s(R.string.mgr_files, 2)
            assertTrue(all().toString(), has(line) && has("Milk") && has("Bread") && has("Apples"))
            assertEquals(true, unfolded(line))
            click(line)
            assertFalse(has("Milk"))
        }
        app(ai().subs("shopping", "Eggs", "Tea"), round) {
            click(s(R.string.mgr_keep))
            val line = s(R.string.mgr_subs, 5)
            assertEquals(false, unfolded(line))
            assertTrue(touchSize(line) >= 48f)
            assertFalse(all().toString(), has("Milk"))
            click(line)
            assertTrue(all().toString(), has("Milk") && has("Tea"))
            turn(891)
            assertEquals("still, after turning", true, unfolded(line))
        }
        app(ai().files("birthday", 1), round) {
            assertTrue(all().toString(), has(s(R.string.mgr_files_one)))
            assertNull("nothing to unfold", unfolded(s(R.string.mgr_files_one)))
        }
        app(ai().subs("birthday", "Cake"), round) { assertTrue(has(s(R.string.mgr_subs_one)) && has("Cake")) }
    }

    // ---------- the whole task ----------

    @Test fun `the whole task opens over the card, and back is the same card with what changed`() {
        val ai = ai().said("shopping", long)
        app(ai, round) { stack ->
            click(s(R.string.mgr_keep))
            click(more)
            click(whole)
            assertEquals(Screen.Destination(Dest.TASK, "shopping"), stack.current)
            assertTrue("the way back by name: ${all()}", canTap(back))
            type(s(R.string.detail_title), "Shopping for the weekend")
            rest(900)
            runBlocking {
                ai.tick.repo.setDone("milk")
                ai.tick.repo.moveToList("shopping", "Home")
            }
            settle()
            click(back)
            assertEquals(round, stack.current)
            assertTrue(all().toString(), has(card(2)) && has("Shopping for the weekend") && has("Home") && has(s(R.string.mgr_subs, 2)))
            assertFalse(has("Milk"))
            assertEquals("unfolded as it was", true, unfolded(less))
            // The back button of the phone does the same.
            click(whole)
            back()
            assertTrue(has(card(2)))
        }
        assertFalse("only looked at", "shopping" in ai.plan.reviewed)
    }

    @Test fun `a subtask opened in the task goes back to the task, and then to the card`() = app(ai(), round) { stack ->
        click(s(R.string.mgr_keep))
        click(whole)
        click("Milk")
        assertEquals(Screen.Destination(Dest.TASK, "milk"), stack.current)
        back()
        assertTrue(canTap(back))
        back()
        assertTrue(has(card(2)) && has("Weekly shopping"))
    }

    @Test fun `ticked in the whole task - the round goes on, and Undo stays`() {
        val ai = ai()
        app(ai, round) {
            click(whole)
            click(check(birthday))
            assertNull(ai.find("birthday"))
            click(back)
            assertTrue("the next card: ${all()}", has(card(2)) && has("Weekly shopping"))
            click("Undo: $birthday")
            assertNotNull(ai.find("birthday"))
            assertTrue("the round goes on where it was", has(card(2)))
            click(s(R.string.mgr_keep))
            click(s(R.string.mgr_keep))
            assertTrue("not counted: ${all()}", has(s(R.string.mgr_summary, 0, 0, 0, 2)))
        }
        assertFalse("birthday" in ai.plan.reviewed)
    }

    @Test fun `deleted in the whole task - the round goes on, and Undo puts it back`() {
        val ai = ai()
        app(ai, round) { stack ->
            click(whole)
            click(s(R.string.detail_delete), last = true)
            assertEquals(round, stack.current)
            assertNull(ai.find("birthday"))
            assertTrue("the next card: ${all()}", has(card(2)))
            click("Undo: $birthday")
            assertNotNull(ai.find("birthday"))
            assertTrue(has(card(2)))
        }
    }

    /** Makes a plain task one that repeats: on Wednesdays, the next time today. */
    private fun AiTick.weekly(id: String) = runBlocking {
        tick.repo.editTask(id) {
            put("remind_at", "2030-01-09T17:00:00.000Z")
            put("repeat", buildJsonObject { put("rule", "FREQ=WEEKLY"); put("start", "2030-01-02T17:00:00.000Z"); put("at", "2030-01-09T17:00:00.000Z") } as JsonObject)
        }
    }

    @Test fun `a task that repeats and is ticked in the whole task has had its turn`() {
        val ai = ai()
        app(ai, round) {
            // It was old when the round began, and repeats since.
            ai.weekly("birthday")
            settle()
            click(whole)
            click(check(birthday))
            assertNotNull("it is open again, for its next time", ai.find("birthday"))
            back()
            assertTrue("the next card: ${all()}", has(card(2)) && !isHeading(birthday))
            click("Undo: $birthday")
            assertTrue("not back to it", has(card(2)))
        }
    }

    @Test fun `somebody else changes the task, and deletes it while it is open`() {
        val ai = ai()
        app(ai, round) { stack ->
            click(whole)
            runBlocking { ai.tick.repo.editTask("birthday") { put("title", "Sam turns forty"); put("description", "In the hall.") } }
            settle()
            back()
            assertTrue(all().toString(), has(card(1)) && has("Sam turns forty") && has("In the hall."))
            click(whole)
            runBlocking { ai.tick.repo.deleteTask("birthday") }
            settle()
            assertEquals("the panel closes by itself", round, stack.current)
            assertTrue(all().toString(), has(card(2)))
        }
    }

    // ---------- the rounds per kind ----------

    @Test fun `every kind has the same block, and what was typed stays while the whole task is open`() {
        val ai = ai().said("birthday", long).said("shopping", long).said("parcel", "At the *neighbours*, number 12.")
        app(ai, round(AiSort.Kind.SMALL)) {
            assertTrue(all().toString(), has(more) && has(s(R.string.mgr_subs, 3)) && canTap(whole))
        }
        app(ai, round(AiSort.Kind.BIG)) {
            assertTrue(has(more) && canTap(whole))
            click(s(R.string.aim_split))
            assertTrue("above the steps too: ${all()}", has(s(R.string.aim_split_ask)) && has(more) && place(whole).bottom < spot(s(R.string.aim_split_ask)).top)
            type(s(R.string.smaller_step, 1), "Ask Sam who comes")
            click(s(R.string.smaller_keep) + ": " + s(R.string.smaller_step, 4))
            click(whole)
            turn(891)
            turn(411)
            click(back)
            assertEquals("Ask Sam who comes", text(s(R.string.smaller_step, 1)))
            click(s(R.string.aim_add_only))
        }
        assertEquals("the one that was left out is not there", 3, runBlocking { ai.tick.repo.openTasks.first() }.count { it.parentId == "birthday" })
        app(ai, round(AiSort.Kind.UNCLEAR)) {
            assertTrue(all().toString(), has("At the neighbours, number 12."))
            type(s(R.string.aim_own), "Fetch the parcel next door")
            click(whole)
            assertTrue(canTap(back))
            back()
            assertEquals("Fetch the parcel next door", text(s(R.string.aim_own)))
            assertTrue("and the ideas", has("Order a cake for Sam"))
        }
        assertEquals("asked once each", 2, ai.ai.paid().size)
    }

    @Test fun `do it now shows the task, and at a step the task it belongs to without its subtasks`() {
        val ai = ai().said("birthday", long).said("shopping", long).files("birthday", 1)
        app(ai, round(AiSort.Kind.SMALL)) {
            click(s(R.string.aim_now))
            assertTrue(all().toString(), has(s(R.string.aim_busy)) && has(s(R.string.mgr_subs, 3)) && has(more) && isHeading("Weekly shopping"))
            assertFalse(has(s(R.string.aim_step_of, "Weekly shopping")))
            click(whole)
            type(s(R.string.detail_title), "Shopping for the weekend")
            rest(900)
            click(back)
            assertTrue("the new name: ${all()}", isHeading("Shopping for the weekend") && has(s(R.string.aim_busy)))
        }
        app(ai, round(AiSort.Kind.BIG)) {
            click(s(R.string.aim_split))
            click(s(R.string.aim_add_do))
            until("the first step") { has(s(R.string.aim_busy)) }
            assertTrue(all().toString(), isHeading("Write down the names of the guests") && has(s(R.string.aim_step_of, birthday)) && has(more))
            assertTrue("no line of subtasks: ${all()}", all().none { it.startsWith(s(R.string.mgr_subs, 4)) || s(R.string.mgr_files_one) in it })
            click(whole)
            assertTrue("the whole task, not the step: ${all()}", has("Choose a cake"))
            back()
            assertTrue(has(s(R.string.aim_busy)))
        }
    }

    @Test fun `ticked or deleted in the whole task while doing it - Done goes on, and ticks nothing twice`() {
        val ticked = ai()
        app(ticked, round(AiSort.Kind.SMALL)) {
            click(s(R.string.aim_now))
            click(whole)
            click(check("Weekly shopping"))
            click(back)
            assertTrue(all().toString(), has(s(R.string.aim_busy)) && canClick("Undo: Weekly shopping"))
            click(s(R.string.aim_done))
            assertTrue(has(s(R.string.aim_out_small)))
        }
        assertFalse("nothing to set aside", "shopping" in ticked.plan.reviewed)
        val weekly = ai()
        app(weekly, round(AiSort.Kind.SMALL)) {
            click(s(R.string.aim_now))
            weekly.weekly("shopping")
            settle()
            click(whole)
            click(check("Weekly shopping"))
            val next = weekly.find("shopping")!!.remindAt
            click(back)
            click(s(R.string.aim_done))
            assertEquals("once", next, weekly.find("shopping")!!.remindAt)
        }
        val gone = ai()
        app(gone, round(AiSort.Kind.SMALL)) {
            click(s(R.string.aim_now))
            click(whole)
            click(s(R.string.detail_delete), last = true)
            assertTrue(all().toString(), has(s(R.string.aim_busy)) && !has(whole))
            click("Undo: Weekly shopping")
            assertNotNull(gone.find("shopping"))
            assertTrue("it is back: ${all()}", has(whole))
        }
    }

    @Test fun `ticked or deleted from the card of a kind brings the next one`() {
        for (deleted in listOf(false, true)) {
            val ai = ai { lengths["birthday"] = 10 to "ai" }
            app(ai, round(AiSort.Kind.SMALL)) {
                click(whole)
                if (deleted) click(s(R.string.detail_delete), last = true)
                else {
                    click(check(birthday))
                    click(back)
                }
                assertTrue("the next card: ${all()}", has("Weekly shopping") && has(s(R.string.aim_now)))
                click("Undo: $birthday")
                assertNotNull(ai.find("birthday"))
                assertTrue(has("Weekly shopping"))
            }
        }
    }

    // ---------- other windows and letters ----------

    @Test fun `on a tablet the task stands beside the round, and the next card closes it`() {
        val ai = ai()
        app(ai, round, 1280, 800) { stack ->
            click(whole)
            assertTrue("both: ${all()}", has(card(1)) && has(s(R.string.detail_add_subtask)))
            assertTrue(canTap(shut) && !has(whole))
            click(shut)
            assertEquals(round, stack.current)
            assertTrue(canTap(whole))

            click(whole)
            click(s(R.string.mgr_keep))
            assertTrue(has(card(2)))
            assertFalse("the task of the card before is closed: ${stack.screens}", Screen.Destination(Dest.TASK, "birthday") in stack.screens)
            assertTrue(canTap(whole))

            // Ticked beside it: the next card, and the task stays there with its Undo.
            click(whole)
            click(check("Weekly shopping"))
            assertTrue(all().toString(), has(card(3)))
            assertTrue("${stack.screens}", Screen.Destination(Dest.TASK, "shopping") in stack.screens)
            click(shut)
            assertFalse("${stack.screens}", stack.screens.any { it is Screen.Destination && it.id == Dest.TASK })
        }
    }

    @Test fun `on a tablet a subtask that was opened beside the card closes with its task`() = app(ai(), round, 1280, 800) { stack ->
        click(s(R.string.mgr_keep))
        click(whole)
        stack.open(Dest.TASK, "milk")
        settle()
        assertTrue(canTap(shut))
        click(shut)
        assertEquals(round, stack.current)
    }

    @Test fun `with large letters and on its side every button can be reached`() {
        for ((width, height) in listOf(411 to 891, 320 to 640, 891 to 411)) for (font in listOf(1.3f, 2f)) app(ai().said("birthday", long), round, width, height, font) {
            val at = "$width × $height, $font"
            click(more)
            for (button in listOf(less, whole, s(R.string.mgr_plan), s(R.string.mgr_delete))) {
                var turns = 0
                while (!(canTap(button) && place(button).bottom <= height && place(button).height > 40f) && turns++ < 30) scroll(80f, s(R.string.mgr_plan))
                assertTrue("$at: $button, ${place(button)}", canTap(button) && place(button).bottom <= height)
            }
            assertEquals("$at: nothing is cut off", emptyList<String>(), cut().filter { "Paragraph" !in it })
        }
    }
}
