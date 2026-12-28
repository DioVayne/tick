package nl.detussenpartij.tick.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.taskedit.ComposerDraft
import nl.detussenpartij.tick.core.taskedit.ComposerDrafts
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * A half-typed task is in the card again after the app was ended: updated, force stopped, or with the phone. Ended here
 * is what that comes down to: nothing left in memory, no saved state of the screens, and only what the phone's store has.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DraftStaysTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val home = Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)
    private val field get() = s(R.string.ui_new_task)
    private val save get() = s(R.string.ui_add)
    private val store = MemoryStore()

    /** One run of the app, from its start to its end. */
    private fun run(vararg screens: Screen, before: SampleTick.() -> Unit = {}, act: AppStage.(SampleTick) -> Unit) {
        ComposerDrafts.clear()
        val tick = SampleTick("en", store = store).apply {
            before()
            runBlocking { repo.refresh() }
        }
        val stack = BackStack(screens.toList().ifEmpty { listOf(FeatureList.START) })
        appStage(tick, content = { Shell(tick.features, stack) }, drafts = true) {
            act(tick)
            // Going to the background writes the last letters (DraftKeeper).
            runBlocking { tick.repo.drafts.write() }
        }
    }

    private fun SampleTick.named(title: String): List<Task> = runBlocking { repo.openTasks.first() }.filter { it.title == title }

    private fun AppStage.start(text: String) {
        click(field, last = true)
        type(field, text)
    }

    @Test fun `what was typed is in the card again, for the list it was typed on, and is saved once`() {
        run(home) {
            start("Sort the shed")
            click(s(R.string.nat_add_more).takeIf(::has) ?: s(R.string.add_more))
            click(s(R.string.add_description))
            type(s(R.string.add_description), "First the bikes")
            click(s(R.string.add_subtasks))
            type(s(R.string.add_subtasks), "Bikes")
            enter(s(R.string.add_subtasks))
            type(s(R.string.add_subtasks), "Too")
        }
        run { tick ->
            assertEquals("Sort the shed", text(field))
            assertTrue("the app opens on All, the task is for Home still: ${all()}", has("In Home"))
            assertTrue(all().toString(), has("First the bikes") && has("Bikes"))
            assertEquals("Too", text(s(R.string.add_subtasks)))
            click(save)
            assertFalse(all().toString(), has(save))
            assertEquals("Home" to "First the bikes", tick.named("Sort the shed").single().let { it.list to it.description })
            assertEquals(tick.named("Sort the shed").single().id, tick.named("Bikes").single().parentId)
        }
        run { tick ->
            assertFalse("it does not come back: ${all()}", has(save))
            assertTrue(tick.named("Sort the shed").size <= 1)
        }
    }

    @Test fun `the cross is the end of it`() {
        run {
            start("Sort the shed")
            runBlocking { it.repo.drafts.write() }
            click(s(R.string.dialog_cancel))
        }
        run { assertFalse(all().toString(), has(save)) }
    }

    @Test fun `its list got another name meanwhile, or is gone, which is said`() {
        run(home) { start("Sort the shed") }
        run(before = { server.renameList("Home", "House") }) {
            assertTrue(all().toString(), has("In House"))
            assertEquals(null, saidLast())
        }
        run(before = { server.renameList("Home", "House"); server.deleteList("House") }) { tick ->
            assertEquals("Sort the shed", text(field))
            assertTrue(all().toString(), has("In Inbox"))
            assertEquals(s(R.string.nat_draft_list_gone, "Home"), saidLast())
            click(save)
            assertEquals(Task.INBOX, tick.named("Sort the shed").single().list)
            assertFalse("Home" in runBlocking { tick.repo.lists.first() }.map { it.name })
        }
    }

    /** As in the web app with a card that was left open: the time stands in the card and stays what it was. */
    @Test fun `a time that went by meanwhile is shown and stays`() {
        val passed = Instant.ofEpochMilli(NOW - 86_400_000)
        run { ComposerDrafts.keep(it.repo.sessions.peek(), ComposerDraft(title = "Sort the shed", remind = passed)) }
        run { tick ->
            assertEquals("Sort the shed", text(field))
            click(save)
            assertEquals(passed, tick.named("Sort the shed").single().remindAt)
        }
    }
}
