package nl.detussenpartij.tick.ui

import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.sharing.TaskShare
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.Notice
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.help.HelpFeature
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.ShareServer
import nl.detussenpartij.tick.screenshots.ShareTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Delete in an open task: the task goes to the trash at once, without a question, and the bar with Undo stands on the
 * screen under it, as after a swipe (`ListActions`). Undo brings all of it back, also without a connection. Only a
 * task other people have too asks first, as the swipe does (`confirmShared` in public/swipe.js).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeleteFlowTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private fun open(id: String) = Screen.Destination(Dest.TASK, id)
    private fun SampleTick.stored(id: String): Task = runBlocking { repo.task(id)!! }
    private fun SampleTick.kids(id: String): Set<String> = runBlocking { repo.openTasks.first() }.filter { it.parentId == id }.map { it.id }.toSet()

    private fun app(tick: SampleTick, lang: String, vararg screens: Screen, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, content = { CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, stack) } }) { act(stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    private val delete: String get() = s(R.string.detail_delete)
    private fun undo(title: String) = s(R.string.render_undo_named, title)

    @Test fun `Delete asks nothing, and Undo brings the task back with its subtasks, with and without a connection`() = both { lang ->
        for (offline in listOf(false, true)) {
            val tick = SampleTick(lang).also { it.server.offline = offline }
            val before = tick.task("shopping")
            app(tick, lang, tasks, open("shopping")) { stack ->
                click(delete)
                assertEquals("the panel is closed, without a question", listOf<Screen>(tasks), stack.screens)
                assertTrue(tick.stored("shopping").deleted && tick.stored("milk").deleted)
                assertTrue("the bar: ${all()}", has(s(R.string.swipe_deleted)) && canClick(undo(before.title)))
                click(undo(before.title))
                assertFalse(tick.stored("shopping").deleted)
                assertEquals(setOf("milk", "bread", "apples"), tick.kids("shopping"))
                assertEquals(before.list to before.position, tick.stored("shopping").let { it.list to it.position })
                assertTrue("back in the list: ${all()}", has(before.title))
                assertFalse("the bar is gone", has(s(R.string.swipe_deleted)))
            }
            // What the server has once there is a connection again.
            tick.server.offline = false
            runBlocking { tick.repo.refresh() }
            assertFalse(tick.stored("shopping").deleted)
            assertEquals(setOf("milk", "bread", "apples"), tick.kids("shopping"))
            assertEquals("nothing was refused", 0, runBlocking { tick.repo.syncState.first() }.aside.size)
        }
    }

    @Test fun `what was typed just before Delete comes back with Undo`() = both { lang ->
        val tick = SampleTick(lang).also { it.server.offline = true }
        val title = tick.task("passport").title
        app(tick, lang, tasks, open("passport")) {
            type(s(R.string.detail_title), "Passport and photo")
            click(s(R.string.detail_add_description))
            type(s(R.string.detail_description), "At the town hall")
            click(delete)
            assertTrue(tick.stored("passport").deleted)
            click(s(R.string.render_undo_named, title))
        }
        tick.server.offline = false
        runBlocking { tick.repo.refresh() }
        val back = tick.stored("passport")
        assertFalse(back.deleted)
        assertEquals("Passport and photo" to "At the town hall", back.title to back.description)
    }

    @Test fun `a subtask that is deleted leaves you in its task, with Undo there`() = both { lang ->
        val tick = SampleTick(lang)
        val milk = tick.task("milk").title
        app(tick, lang, tasks, open("shopping"), open("milk")) { stack ->
            click(delete)
            assertEquals(listOf(tasks, open("shopping")), stack.screens)
            assertEquals(setOf("bread", "apples"), tick.kids("shopping"))
            assertTrue("the bar over the open task: ${all()}", canClick(undo(milk)))
            assertTrue("above its buttons, not over them", place(undo(milk)).bottom <= place(delete).top)
            click(undo(milk))
            assertEquals(setOf("milk", "bread", "apples"), tick.kids("shopping"))
            assertEquals(open("shopping"), stack.current)
        }
    }

    /** A notification opens its task over whatever is on the screen: also there Undo has to be in reach. */
    @Test fun `on a screen without tasks the bar is there too`() {
        val tick = SampleTick("en")
        app(tick, "en", tasks, Screen.Destination(HelpFeature.HELP), open("bill")) { stack ->
            click(delete)
            assertEquals(Screen.Destination(HelpFeature.HELP), stack.current)
            click(undo("Pay the energy bill"))
            assertFalse(tick.stored("bill").deleted)
        }
    }

    @Test fun `a task Alex is on asks first, and Undo gives it back with everyone on it`() = both { lang ->
        val share = ShareTick(lang)
        val tick = share.tick
        // Sam's own task with Alex on it, and a task of Alex that Sam is on.
        for (id in listOf("birthday", "parcel")) app(tick, lang, tasks, open(id)) { stack ->
            val title = tick.task(id).title
            val question = s(R.string.detail_confirm_delete_shared, title)
            val people = TaskShare.of(tick.task(id))!!.members.map { it.name to it.accepted }
            click(delete)
            assertTrue("$id: ${all()}", has(question))
            click(s(R.string.dialog_cancel))
            assertFalse(has(question) || tick.stored(id).deleted)
            click(delete)
            click(delete, last = true)
            assertTrue(tick.stored(id).deleted)
            assertEquals(listOf<Screen>(tasks), stack.screens)
            click(undo(title))
            assertFalse(tick.stored(id).deleted)
            assertEquals(people, TaskShare.of(tick.stored(id))!!.members.map { it.name to it.accepted })
        }
    }

    @Test fun `a task that was offered but nobody took does not ask`() {
        val share = ShareTick("en") { shares["passport"] = mutableListOf(ShareServer.Member("s9", sanne, "pending")) }
        app(share.tick, "en", tasks, open("passport")) {
            click(delete)
            assertTrue(share.tick.stored("passport").deleted)
            assertEquals(Notice.Kind.DELETED, share.tick.listActions.notices.value.single().kind)
        }
    }
}
