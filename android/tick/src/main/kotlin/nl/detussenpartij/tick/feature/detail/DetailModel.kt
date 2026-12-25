package nl.detussenpartij.tick.feature.detail

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.logic.CalendarLink

/**
 * What the detail panel shows of one task.
 *
 * @property kids its subtasks, open and completed, in their order.
 * @property parent the task it is a subtask of, or null.
 */
internal data class DetailModel(val task: Task, val kids: List<Task>, val parent: Task?)

/** What the panel knows about its task: nothing yet, the task, or that it is gone (deleted, here or elsewhere). */
internal sealed interface Loaded {
    data object Loading : Loaded
    data object Gone : Loaded
    data class Here(val model: DetailModel) : Loaded
}

internal object DetailData {
    /**
     * The task [id] as the phone has it, following every change. A task that was ticked stays (it is in the
     * completed ones then); a task that went to the trash, or that the phone no longer knows, is [Loaded.Gone].
     */
    fun of(repo: TickRepository, id: String): Flow<Loaded> = combine(repo.openTasks, repo.recentlyDone) { open, done ->
        val all = open + done
        // Between "open" and "completed" a task can be in neither list for a moment: then ask for it by its id.
        val task = all.firstOrNull { it.id == id } ?: repo.task(id)
        if (task == null || task.deleted) Loaded.Gone
        else Loaded.Here(model(task, all, parent = task.parentId?.let { p -> all.firstOrNull { it.id == p } ?: repo.task(p) }))
    }.distinctUntilChanged()

    fun model(task: Task, all: List<Task>, parent: Task?): DetailModel =
        DetailModel(task, all.filter { it.parentId == task.id && !it.deleted }.sortedWith(compareBy<Task> { it.position }.thenBy { it.id }), parent)

    /**
     * The subtasks the panel lists (`drawSubtasks` in detail.js): of a completed task all of them, of an open task
     * the open ones and those ticked while the panel was open ([ticked]), so a tick does not make its row jump away.
     */
    fun shownKids(model: DetailModel, ticked: Set<String>): List<Task> =
        if (model.task.done) model.kids else model.kids.filter { !it.done || it.id in ticked }

    /** Is the task shared with someone (its own share, or a shared list)? Then deleting it deletes it for them too. */
    fun shared(task: Task): Boolean = listOf("share", "shared_list").any { key -> task.json[key].let { it != null && it !is JsonNull } }

    /**
     * The line under the panel that says what happened to a change (`detail.saving`, `detail.saved`,
     * `detail.saved_offline`), or null while nothing was changed in this visit.
     *
     * @param typing a title or notes are being typed and not saved yet.
     * @param changed something was saved since the panel opened.
     */
    fun status(typing: Boolean, changed: Boolean, sync: SyncState): Int? = when {
        typing -> R.string.detail_saving
        !changed -> null
        sync.waiting > 0 && (sync.offline || !sync.syncing) -> R.string.detail_saved_offline
        sync.waiting > 0 -> R.string.detail_saving
        else -> R.string.detail_saved
    }
}

/**
 * "Add to calendar": the task as an appointment in the phone's own calendar app, on its "new event" screen with the
 * title and the time filled in (half an hour, or as long as the task takes). Nothing is saved until the person says
 * so there. Without a calendar app: the same screen of Google Calendar in the browser.
 */
internal object DetailCalendar {
    fun event(task: Task): CalendarLink.Event? {
        val at = task.remindAt ?: return null
        val minutes = (task.json["duration_min"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        return CalendarLink.event(task.title, at, minutes)
    }

    /** The intent for the calendar app. */
    fun insert(event: CalendarLink.Event): Intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE, event.title)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.start.toEpochMilli())
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end.toEpochMilli())

    fun add(context: Context, task: Task) {
        val event = event(task) ?: return
        try {
            context.startActivity(insert(event).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CalendarLink.googleUrl(event))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
                // Nothing on this phone opens a calendar or a link.
            }
        }
    }
}
