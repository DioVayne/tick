package nl.detussenpartij.tick.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.SampleTick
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

/**
 * What the person confirms is what they saw: emptying the trash and clearing a list say which tasks they are about, and
 * a task that could not go to its list says where it is. On the screens of the app, against a Tick that knows lists by
 * their id and takes `ids`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SeenListsTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private fun toast(): String? = ShadowToast.getTextOfLatestToast()
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    private fun tick(points: Boolean = true, lang: String = "en") = SampleTick(lang).also {
        it.server.points = points
        runBlocking { it.repo.refresh() }
        it.server.changes.clear()
    }

    private fun app(tick: SampleTick, vararg over: Screen, lang: String = "en", act: AppStage.() -> Unit) =
        appStage(tick, lang, dialogs = true, content = { Shell(tick.features, BackStack(listOf<Screen>(tasks) + over)) }, act = act)

    private val menu = Screen.Destination(Dest.LIST_MENU, "Home")

    @Before fun fresh() = ShadowToast.reset()

    @Test fun `clearing a list names the number first, and sends exactly those`() {
        val tick = tick()
        app(tick, menu) {
            click(s(R.string.nat_clear_done))
            // "Return the library books" and "Book the summer holiday"; the subtask of the second goes with it, uncounted.
            assertTrue(all().toString(), has("The 2 completed tasks in \"Home\" go to the trash."))
            click(s(R.string.slist_clear))
            assertEquals("""POST /api/lists/clear-done {"name":"Home","id":"list-Home","ids":["books","holiday"]}""", tick.server.changes.single())
            assertEquals(s(R.string.slist_cleared, 2), toast())
        }
    }

    @Test fun `clearing a list with nothing in it, or without a connection, offers nothing to confirm`() {
        val tick = tick()
        app(tick, Screen.Destination(Dest.LIST_MENU, "Groceries")) {
            click(s(R.string.nat_clear_done))
            assertTrue(all().toString(), has(s(R.string.nat_clear_done_none)))
            assertFalse(canClick(s(R.string.slist_clear)))
        }
        app(tick, menu) {
            tick.server.offline = true
            click(s(R.string.nat_clear_done))
            assertTrue(all().toString(), has(s(R.string.store_change_refused, s(R.string.api_offline))))
            assertFalse(canClick(s(R.string.slist_clear)))
        }
        assertEquals(emptyList<String>(), tick.server.changes.toList())
    }

    @Test fun `while the tasks are being counted there is nothing to confirm yet`() {
        val tick = tick()
        app(tick, menu) {
            val gate = tick.slow { "done=1" in it.url }
            click(s(R.string.nat_clear_done))
            gate.arrived()
            settle()
            assertTrue(all().toString(), has(s(R.string.trash_loading)) && !canClick(s(R.string.slist_clear)))
            gate.release()
            until("the number") { canClick(s(R.string.slist_clear)) }
        }
    }

    @Test fun `emptying the trash is about what is on the screen, not what was deleted elsewhere meanwhile`() {
        val tick = tick()
        app(tick, Screen.Destination(Dest.TRASH)) {
            click(s(R.string.trash_empty))
            // Another device deletes a task while the question is open.
            tick.server.send(HttpRequest("DELETE", SampleTick.BASE + "/api/tasks/parcel"))
            click(s(R.string.trash_empty), last = true)
            assertTrue(all().toString(), has("Pick up the parcel") && !has("Buy a present for Alex"))
        }
        val sent = tick.server.changes.single { "/api/trash/empty" in it }
        assertTrue(sent, "\"gift\"" in sent && "parcel" !in sent)
        assertNotNull(tick.repo.trash.value.tasks.singleOrNull { it.id == "parcel" })
        assertNull(runBlocking { tick.repo.task("gift") })
    }

    @Test fun `a list on the screen that gets another name elsewhere stays on the screen, under that name`() {
        val tick = tick()
        val home = Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)
        val stack = BackStack(listOf<Screen>(home, Screen.Destination(Dest.SEARCH, home.arg)))
        appStage(tick, content = { Shell(tick.features, stack) }) {
            tick.server.renameList("Home", "House")
            runBlocking { tick.repo.refresh() }
            settle()
            back()
            assertEquals(listOf<Screen>(Screen.Destination(Dest.TASKS, TaskView.OneList("House").arg)), stack.screens)
            assertTrue(all().toString(), has("House") && has("Water the plants") && !has("Home"))
        }
    }

    @Test fun `a new task whose list was taken is in Inbox, one that was moved stayed, and that is said until it was read`() {
        for (lang in listOf("en", "nl")) {
            val tick = tick(lang = lang)
            val list = if (lang == "nl") "Thuis" else "Home"
            tick.server.taken = list
            runBlocking {
                tick.repo.addTask("Order the \u201Cbig\u201D cake", list = list)
                tick.repo.moveToList("passport", list)
                tick.repo.refresh()
            }
            assertEquals(Task.INBOX, tick.task("passport").list)
            val made: Task = runBlocking { tick.repo.openTasks.first() }.single { it.title.startsWith("Order") }
            assertEquals(Task.INBOX, made.list)
            appStage(tick, lang, dialogs = true, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look) }) {
                val title = s(R.string.nat_list_changed_title)
                assertTrue(all().toString(), has(title) && has(s(R.string.store_list_changed, made.title, list) + "\n\n" + s(R.string.nat_list_changed_stay, tick.task("passport").title, list)))
                click(s(R.string.nat_ok))
                assertFalse(all().toString(), has(title))
            }
            assertEquals("told once", 0, runBlocking { tick.repo.listsTaken.first() }.size)
        }
    }
}
