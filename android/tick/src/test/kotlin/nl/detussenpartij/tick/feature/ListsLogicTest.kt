package nl.detussenpartij.tick.feature

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.DoneSearch
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.data.TrashState
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.tasklist.DoneHits
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.lists.ListMenuRules
import nl.detussenpartij.tick.feature.lists.ListMenuRules.Item
import nl.detussenpartij.tick.feature.lists.ListMenuRules.Rename
import nl.detussenpartij.tick.feature.lists.OnlineText
import nl.detussenpartij.tick.feature.lists.Say
import nl.detussenpartij.tick.feature.lists.SearchText
import nl.detussenpartij.tick.feature.lists.SearchText.Note
import nl.detussenpartij.tick.feature.lists.TrashRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

/** The decisions of the feature `lists` that need no screen: the menu of a list, what a search says, the rows of the trash. */
class ListsLogicTest {
    private val lists = listOf(TaskList("Inbox"), TaskList("Home", open = 3), TaskList("Work"), TaskList("Family", shared = true), TaskList("École"))

    // ---------- the menu of a list (public/listmenu.js) ----------

    /** `openListMenu`: "vaste lijsten hebben geen menu", and no merging with a shared list. */
    @Test fun `Inbox has no menu, and a shared list can only be renamed and cleared`() {
        assertEquals(emptyList<Item>(), ListMenuRules.items(lists[0]))
        assertEquals(emptyList<Item>(), ListMenuRules.items(null))
        assertEquals(listOf(Item.RENAME, Item.MOVE, Item.CLEAR, Item.DELETE), ListMenuRules.items(lists[1]))
        assertEquals(listOf(Item.RENAME, Item.CLEAR), ListMenuRules.items(lists[3]))
    }

    /** `showTargets`: every other list that is not shared, Inbox first. */
    @Test fun `the tasks of a list can go to every other list that is not shared`() {
        assertEquals(listOf("Inbox", "Work", "École"), ListMenuRules.targets(lists, "Home"))
        assertEquals(listOf("Inbox", "Home", "Work"), ListMenuRules.targets(lists, "École"))
    }

    /** `commitRename`: another list with that name is a merge under its spelling; the list itself does not count. */
    @Test fun `a new name is a rename, and the name of another list a merge under that list's spelling`() {
        assertEquals(Rename.Plain("Garden"), ListMenuRules.rename(lists, "Home", "  Garden "))
        assertEquals("other capitals of its own name: a plain rename", Rename.Plain("HOME"), ListMenuRules.rename(lists, "Home", "HOME"))
        assertEquals(Rename.Merge("Work"), ListMenuRules.rename(lists, "Home", " work"))
        assertEquals(Rename.Merge("Inbox"), ListMenuRules.rename(lists, "Home", "inbox"))
        assertEquals("an accent counts", Rename.Plain("Ecole"), ListMenuRules.rename(lists, "Home", "Ecole"))
        assertEquals(Rename.Nothing, ListMenuRules.rename(lists, "Home", "Home"))
        assertEquals(Rename.Nothing, ListMenuRules.rename(lists, "Home", "   "))
    }

    /** The server refuses to merge shared lists (`err.list_shared_merge`): the app says so before it tries. */
    @Test fun `a shared list does not merge, in either direction`() {
        assertEquals(Rename.Shared, ListMenuRules.rename(lists, "Home", "family"))
        assertEquals(Rename.Shared, ListMenuRules.rename(lists, "Family", "Work"))
        assertEquals(Rename.Plain("Relatives"), ListMenuRules.rename(lists, "Family", "Relatives"))
    }

    // ---------- what only the server can do ----------

    @Test fun `what did not happen is said in the words of the screen, or with the server's reason`() {
        assertNull(OnlineText.failure(Online.Ok(2)))
        assertEquals(Say(R.string.store_change_refused, listOf(Say(R.string.api_offline))), OnlineText.failure(Online.Offline))
        assertEquals(Say(R.string.trash_offline), OnlineText.failure(Online.Offline, offline = Say(R.string.trash_offline)))
        assertEquals(Say(R.string.store_change_refused, listOf(Say(R.string.err_forbidden))), OnlineText.failure(Online.Refused("err.forbidden", "Not allowed")))
        assertEquals(Say(R.string.store_change_refused, listOf("Not today")), OnlineText.failure(Online.Refused("err.from_a_newer_tick", "Not today")))
        assertEquals(Say(R.string.store_change_refused, listOf("err.from_a_newer_tick")), OnlineText.failure(Online.Refused("err.from_a_newer_tick", "")))
        assertEquals(Say(R.string.err_list_shared_merge), OnlineText.failure(Online.Refused("err.list_shared_merge", "x")))
    }

    /** What this phone changed has to reach the server first: said in words, not as a key. */
    @Test fun `what has to wait for another change says so`() {
        assertEquals(Say(R.string.nat_change_waits), OnlineText.failure(Online.Refused(TickRepository.CHANGE_WAITS, null)))
    }

    @Test fun `the question before clearing says how many tasks it is about, or why it cannot`() {
        fun found(n: Int) = DoneSearch.Page(List(n) { Task.fromJson(JsonObject(mapOf("id" to JsonPrimitive("done-$it"), "title" to JsonPrimitive("Done"))))!! }, more = false)
        assertEquals(Say(R.string.trash_loading), OnlineText.clearing("Home", null))
        assertEquals(Say(R.string.nat_clear_done_none), OnlineText.clearing("Home", found(0)))
        assertEquals(Say(R.string.nat_clear_done_text_one, listOf("Home")), OnlineText.clearing("Home", found(1)))
        assertEquals(Say(R.string.nat_clear_done_text, listOf(3, "Home")), OnlineText.clearing("Home", found(3)))
        assertEquals(OnlineText.NO_CONNECTION, OnlineText.clearing("Home", DoneSearch.Offline))
        assertEquals(Say(R.string.nat_clear_done_failed), OnlineText.clearing("Home", DoneSearch.Failed))
    }

    /** `slist.cleared` and `slist.cleared_one`. */
    @Test fun `clearing says how many tasks went to the trash`() {
        assertEquals(Say(R.string.nat_clear_done_none), OnlineText.cleared(0))
        assertEquals(Say(R.string.slist_cleared_one), OnlineText.cleared(1))
        assertEquals(Say(R.string.slist_cleared, listOf(4)), OnlineText.cleared(4))
    }

    // ---------- searching (public/render.js: the empty line in `render`, and `searchNote`) ----------

    @Test fun `an empty search screen says nothing found only when the done tasks were searched too`() {
        val all = TaskView.All
        assertEquals(R.string.render_nothing_found, SearchText.empty(all, searching = true, DoneHits.Status.OK))
        assertEquals(R.string.render_searching_done, SearchText.empty(all, searching = true, DoneHits.Status.LOADING))
        assertEquals(R.string.render_nothing_open_found, SearchText.empty(all, searching = true, DoneHits.Status.ERROR))
        assertEquals(R.string.render_nothing_open_found, SearchText.empty(all, searching = true, DoneHits.Status.OFFLINE))
        assertEquals("Today has no done tasks to wait for", R.string.render_nothing_found, SearchText.empty(TaskView.Today, searching = true, DoneHits.Status.NONE))
        assertEquals(R.string.render_nothing_to_do, SearchText.empty(all, searching = false, DoneHits.Status.NONE))
        assertEquals(R.string.render_nothing_to_do, SearchText.empty(TaskView.OneList("Home"), searching = false, DoneHits.Status.NONE))
        assertEquals("never had a task", R.string.render_list_empty, SearchText.empty(all, searching = false, DoneHits.Status.NONE, known = false))
        assertEquals(R.string.today_empty, SearchText.empty(TaskView.Today, searching = false, DoneHits.Status.NONE))
    }

    @Test fun `under the results stands what is going on with the done tasks`() {
        fun hits(status: DoneHits.Status, more: Boolean = false, loadingMore: Boolean = false) = DoneHits("rent", null, status, more = more, loadingMore = loadingMore)
        assertEquals(Note.SEARCHING, SearchText.note(hits(DoneHits.Status.LOADING), any = true))
        assertEquals("the line in the middle says it already", Note.NONE, SearchText.note(hits(DoneHits.Status.LOADING), any = false))
        assertEquals(Note.LOADING_MORE, SearchText.note(hits(DoneHits.Status.LOADING, loadingMore = true), any = true))
        assertEquals(Note.FAILED, SearchText.note(hits(DoneHits.Status.ERROR), any = false))
        assertEquals(Note.OFFLINE, SearchText.note(hits(DoneHits.Status.OFFLINE), any = true))
        assertEquals(Note.MORE, SearchText.note(hits(DoneHits.Status.OK, more = true), any = true))
        assertEquals(Note.NONE, SearchText.note(hits(DoneHits.Status.OK), any = true))
        assertEquals(Note.NONE, SearchText.note(DoneHits(), any = true))
    }

    @Test fun `a search asks for the list it started from, and can start with a text`() {
        assertEquals("Home", SearchText.list(TaskView.OneList("Home")))
        assertNull(SearchText.list(TaskView.All))
        assertEquals(TaskView.All to "", SearchText.from(TaskView.All.arg))
        assertEquals(TaskView.OneList("Home") to "rent due", SearchText.from(TaskView.OneList("Home").arg + "\nrent due"))
        assertEquals(TaskView.All to "", SearchText.from(null))
    }

    // ---------- the trash (public/trash.js) ----------

    private fun trashed(id: String, vararg more: Pair<String, String?>): Task {
        val fields = mapOf("id" to id, "title" to "Task $id", "list" to "Inbox", "user_id" to "u1", "deleted_at" to "2030-01-09T10:00:00.000Z") + more
        return Task.fromJson(JsonObject(fields.mapValues { (_, v) -> JsonPrimitive(v) }))!!
    }

    /** `trashItem`: when, the list unless Inbox, and no "delete for good" on a subtask of someone else's task. */
    @Test fun `a row of the trash says when and from which list, and what can be done with it`() {
        val times = TaskTimes(ZoneId.of("Europe/Amsterdam"), "en")
        val rows = TrashRows.rows(
            listOf(trashed("a"), trashed("b", "list" to "Home", "deleted_at" to "2030-07-01T18:30:00.000Z"), trashed("c", "user_id" to "u2"), trashed("d", "user_id" to "u2", "parent_id" to "c")),
            userId = "u1",
            times = times,
        )
        assertEquals(listOf("9 Jan, 11:00", "1 Jul, 20:30", "9 Jan, 11:00", "9 Jan, 11:00"), rows.map { it.deleted })
        assertEquals(listOf(null, "Home", null, null), rows.map { it.list })
        assertEquals(listOf(false, false, true, true), rows.map { it.foreign })
        assertEquals(listOf(true, true, true, false), rows.map { it.canPurge })
        assertEquals("9 jan, 11:00", TrashRows.rows(listOf(trashed("a")), "u1", TaskTimes(ZoneId.of("Europe/Amsterdam"), "nl")).single().deleted)
    }

    /** `renderTrash`: loading or offline before the first answer, "The trash is empty." after it. */
    @Test fun `an empty trash says why it is empty`() {
        assertEquals(R.string.trash_loading, TrashRows.instead(TrashState()))
        assertEquals(R.string.trash_loading, TrashRows.instead(TrashState(TrashState.Status.LOADING)))
        assertEquals(R.string.trash_nothing, TrashRows.instead(TrashState(TrashState.Status.OK)))
        assertEquals(R.string.trash_offline, TrashRows.instead(TrashState(TrashState.Status.OFFLINE)))
        assertEquals(R.string.nat_trash_failed, TrashRows.instead(TrashState(TrashState.Status.ERROR)))
        assertNull("what was fetched before stays on the screen", TrashRows.instead(TrashState(TrashState.Status.OFFLINE, listOf(trashed("a")))))
    }
}
