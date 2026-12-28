package nl.detussenpartij.tick.feature.lists

import nl.detussenpartij.tick.ServerText
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.sharing.ListShare
import android.content.Context
import androidx.annotation.StringRes
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.DoneSearch
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.data.TrashState
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.sharing.ReportRules
import nl.detussenpartij.tick.core.sync.ListRules
import nl.detussenpartij.tick.core.tasklist.DoneHits
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.TaskView
import java.time.format.DateTimeFormatter

/** A text of the app with what goes into its `{…}` places; such a value can be a text of the app itself. */
internal data class Say(@param:StringRes val id: Int, val args: List<Any> = emptyList())

internal fun Context.text(say: Say): String = getString(say.id, *say.args.map { if (it is Say) text(it) else it }.toTypedArray())

/** A short message over the screen, as `toast` in the web app: red unless it says that something went well ([ok]). */
internal fun Context.say(say: Say, ok: Boolean = false) = Tell.show(applicationContext, text(say), ok)

/** What the app says when something that needs the server did not happen. */
internal object OnlineText {
    /** "Change refused: no connection": for a change that only the server can make, on a screen without words of its own for it. */
    val NO_CONNECTION = Say(R.string.store_change_refused, listOf(Say(R.string.api_offline)))

    /**
     * Null when it went well. Without a connection: [offline], in the words of the screen it happened on. Refused:
     * the server's own reason, as the web app shows it.
     */
    fun failure(res: Online, offline: Say = NO_CONNECTION): Say? = when (res) {
        is Online.Ok -> null
        Online.Offline -> offline
        is Online.Refused -> when (res.key) {
            // Says what to do about it, so it needs no "Change refused" in front.
            "err.list_shared_merge" -> Say(R.string.err_list_shared_merge)
            TickRepository.CHANGE_WAITS -> Say(R.string.nat_change_waits)
            else -> Say(R.string.store_change_refused, listOf(ServerText.reason(res.error, ::Say)))
        }
    }

    /** The question before "Clear completed tasks", about the tasks that were [found] in the list [name]; null while they are being counted. */
    fun clearing(name: String, found: DoneSearch?): Say = when (found) {
        null -> Say(R.string.trash_loading)
        DoneSearch.Offline -> NO_CONNECTION
        DoneSearch.Failed -> Say(R.string.nat_clear_done_failed)
        is DoneSearch.Page -> when (val n = found.tasks.size) {
            0 -> Say(R.string.nat_clear_done_none)
            1 -> Say(R.string.nat_clear_done_text_one, listOf(name))
            else -> Say(R.string.nat_clear_done_text, listOf(n, name))
        }
    }

    /** After "Clear completed tasks": how many went to the trash, or that there were none. */
    fun cleared(count: Int): Say = when (count) {
        0 -> Say(R.string.nat_clear_done_none)
        1 -> Say(R.string.slist_cleared_one)
        else -> Say(R.string.slist_cleared, listOf(count))
    }
}

/** What the menu of a list offers and what a typed name means: the rules of public/listmenu.js, without a screen. */
internal object ListMenuRules {
    enum class Item { SHARE, MEMBERS, NOTIFY, RENAME, MOVE, CLEAR, REPORT, DELETE, LEAVE }

    /**
     * Inbox has no menu. A shared list can be renamed and cleared; moving its tasks away is refused by the server.
     * With [sharing] (the screen with the members of a list is there, `Dest.LIST_SHARE`) a list of your own can be
     * shared and, as its owner, deleted; in someone else's list you see who is in it and can leave. Without it the
     * menu knows nothing of sharing (nor of its notifications, [Item.NOTIFY]), and a shared list can only be renamed and cleared here. With [reports] (a public
     * Tick) someone else's list can be reported.
     */
    fun items(list: TaskList?, sharing: Boolean = false, reports: Boolean = false): List<Item> = when {
        list == null || list.isInbox -> emptyList()
        list.shared && !sharing -> listOf(Item.RENAME, Item.CLEAR)
        list.shared && ListShare.of(list)?.mine == true -> listOf(Item.SHARE, Item.NOTIFY, Item.RENAME, Item.CLEAR, Item.DELETE)
        list.shared -> listOfNotNull(Item.MEMBERS, Item.NOTIFY, Item.RENAME, Item.CLEAR, Item.REPORT.takeIf { reports && ReportRules.list(ListShare.of(list)) }, Item.LEAVE)
        sharing -> listOf(Item.SHARE, Item.RENAME, Item.MOVE, Item.CLEAR, Item.DELETE)
        else -> listOf(Item.RENAME, Item.MOVE, Item.CLEAR, Item.DELETE)
    }

    /** Who else loses a shared list of your own when it is deleted: the members that joined (`confirmDelete`). */
    fun losers(list: TaskList?): List<String> = ListShare.of(list)?.takeIf { it.mine }?.members.orEmpty().filter { it.accepted }.map { it.name }

    /** Where the tasks of the list [name] can go: every other list that is not shared, in the order of the drawer (Inbox first). */
    fun targets(lists: List<TaskList>, name: String): List<String> = lists.filter { it.name != name && !it.shared }.map { it.name }

    sealed interface Rename {
        /** Nothing typed, or the name it has. */
        data object Nothing : Rename

        data class Plain(val to: String) : Rename

        /** Another list has that name: the question is whether the two become one, under the spelling of [target]. */
        data class Merge(val target: String) : Rename

        /** That would join it with a shared list, which the server refuses. */
        data object Shared : Rename
    }

    /**
     * What typing [typed] as the new name of [from] comes to (`commitRename`). Another list with that name, capitals
     * aside, is a merge; the list itself does not count, so "work" to "Work" is a plain rename.
     */
    fun rename(lists: List<TaskList>, from: String, typed: String): Rename {
        val value = typed.trim()
        if (value.isEmpty() || value == from) return Rename.Nothing
        val target = lists.firstOrNull { it.name != from && ListRules.same(it.name, value) } ?: return Rename.Plain(value)
        val shared = target.shared || lists.firstOrNull { it.name == from }?.shared == true
        return if (shared) Rename.Shared else Rename.Merge(target.name)
    }
}

/** What the search screen says when there is nothing to show, and under what it found (`render` and `searchNote` in public/render.js). */
internal object SearchText {
    /**
     * The line in the middle of an empty screen. "Nothing found" only when the done tasks were searched too; otherwise
     * it says what is still coming or missing. Today only searches itself. Without a search text: the list is empty,
     * and with [known] (`FirstUse`) somebody emptied it.
     */
    @StringRes
    fun empty(view: TaskView, searching: Boolean, status: DoneHits.Status, known: Boolean = true): Int = when {
        !searching -> if (view == TaskView.Today) R.string.today_empty else if (known) R.string.render_nothing_to_do else R.string.render_list_empty
        view == TaskView.Today -> R.string.render_nothing_found
        status == DoneHits.Status.OK -> R.string.render_nothing_found
        status == DoneHits.Status.LOADING || status == DoneHits.Status.NONE -> R.string.render_searching_done
        else -> R.string.render_nothing_open_found
    }

    /** What stands under the results about the done tasks. */
    enum class Note { NONE, SEARCHING, LOADING_MORE, FAILED, OFFLINE, MORE }

    /** @param any there are rows on the screen (without them the line in the middle says that it is searching). */
    fun note(hits: DoneHits, any: Boolean): Note = when (hits.status) {
        DoneHits.Status.NONE -> Note.NONE
        DoneHits.Status.LOADING -> if (!any) Note.NONE else if (hits.loadingMore) Note.LOADING_MORE else Note.SEARCHING
        DoneHits.Status.ERROR -> Note.FAILED
        DoneHits.Status.OFFLINE -> Note.OFFLINE
        DoneHits.Status.OK -> if (hits.more) Note.MORE else Note.NONE
    }

    /**
     * What the search screen was opened with (`Dest.SEARCH`): the view it searches from and, after a line end, a text
     * that is searched for at once.
     */
    fun from(arg: String?): Pair<TaskView, String> = TaskView.parse(arg?.substringBefore('\n')) to arg?.substringAfter('\n', "").orEmpty()

    /** The list a search from [view] asks the server for; null is every list. Today asks nothing. */
    fun list(view: TaskView): String? = (view as? TaskView.OneList)?.name
}

/** A deleted task as the trash shows it (`trashItem` in public/trash.js). */
internal data class TrashRow(
    val id: String,
    val title: String,
    /** "9 Jan, 11:00": when it was deleted. */
    val deleted: String,
    /** Its list, unless that is Inbox. */
    val list: String?,
    /** Someone else's task: deleting for good only takes it out of this trash. */
    val foreign: Boolean,
    /** False for a subtask of someone else's task: only its owner deletes that for good. */
    val canPurge: Boolean,
)

internal object TrashRows {
    /** The deleted tasks with [typed] in the title; without anything typed all of them (`renderTrash`). */
    fun found(tasks: List<Task>, typed: String): List<Task> = if (typed.isEmpty()) tasks else tasks.filter { typed.lowercase() in it.title.lowercase() }

    fun rows(tasks: List<Task>, userId: String?, times: TaskTimes): List<TrashRow> {
        val at = DateTimeFormatter.ofPattern("d MMM, HH:mm", times.locale).withZone(times.zone)
        return tasks.map { t ->
            val foreign = userId != null && t.json.text("user_id").let { it != null && it != userId }
            TrashRow(
                id = t.id,
                title = t.title,
                deleted = t.deletedAt?.let { at.format(it).replace(".", "") }.orEmpty(),
                list = t.list.takeIf { it != Task.INBOX },
                foreign = foreign,
                canPurge = !(foreign && t.parentId != null),
            )
        }
    }

    /** What the screen says instead of rows; null when there are rows (or the note and an empty line). */
    @StringRes
    fun instead(state: TrashState): Int? = when {
        state.tasks.isNotEmpty() -> null
        state.status == TrashState.Status.OK -> R.string.trash_nothing
        state.status == TrashState.Status.OFFLINE -> R.string.trash_offline
        state.status == TrashState.Status.ERROR -> R.string.nat_trash_failed
        else -> R.string.trash_loading
    }
}
