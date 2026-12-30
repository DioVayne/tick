package nl.detussenpartij.tick.core.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.sync.Aftermath
import nl.detussenpartij.tick.core.sync.SyncJobs
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.logic.ReminderTask
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the buttons of a notification need from the data layer; `TickRepository` in the app. */
interface NoticeBackend {
    /** The task as the phone has it, also when it is done or in the trash; null when the phone does not know it. */
    suspend fun task(taskId: String): ReminderTask?

    /** Fetches the tasks from the server; false when that did not work. */
    suspend fun refresh(): Boolean

    /**
     * Ticks the task (through the outbox: works offline). With [occurrence], only when a repeating task is still on
     * that time: it may have been ticked elsewhere since the notification came.
     */
    suspend fun done(taskId: String, occurrence: String?)

    /** Moves the reminder [minutes] ahead from now (through the outbox). [occurrence]: as in [done]. */
    suspend fun snooze(taskId: String, minutes: Int, occurrence: String?)

    /** A button only the server can do: `POST` [path] with an empty body. */
    suspend fun post(path: String): ApiResult
}

/**
 * What the buttons of a notification do: the same as in the web app's service worker (`notificationclick` in
 * `public/sw.js`).
 *
 * - **Done** and **In 1 hour** change the task on the phone and go to the server through the outbox, so they work
 *   without a connection. The notification goes at once.
 * - **Tomorrow**, **Accept**, **Decline** and **To free moment** are the server's to do. The notification stays until
 *   the server answered: when it did not work the text says why (the server's own `failed` texts, else the app's)
 *   and the buttons stay to try again; without a login the buttons go, a tap opens Tick. When the task rang again
 *   meanwhile that notification stays as it is: the answer is not about it.
 */
class NoticeButtons(
    private val backend: NoticeBackend,
    private val board: NoticeBoard,
    /** The app's own text for a button that failed ("offline", "auth", "server"), for a notification without the server's. */
    private val fallback: (kind: String, status: Int) -> String? = { _, _ -> null },
) {
    suspend fun press(notice: Notice, kind: String) {
        val taskId = notice.taskId
        when {
            kind == Notice.DONE && taskId != null -> local(notice) { backend.done(taskId, notice.occurrence) }
            kind == Notice.SNOOZE && taskId != null -> local(notice) { backend.snooze(taskId, SNOOZE_MINUTES, notice.occurrence) }
            kind == Notice.TOMORROW && taskId != null -> server(notice, "/api/tasks/$taskId/tomorrow")
            kind == Notice.FREE && taskId != null -> free(notice, taskId)
            (kind == Notice.ACCEPT || kind == Notice.DECLINE) && notice.shareId != null -> server(notice, "/api/shares/${notice.shareId}/$kind")
            (kind == Notice.ACCEPT || kind == Notice.DECLINE) && notice.listInviteId != null -> server(notice, "/api/shared-lists/${notice.listInviteId}/$kind")
            else -> board.cancel(notice)
        }
    }

    private suspend fun local(notice: Notice, change: suspend () -> Unit) {
        board.cancel(notice)
        val taskId = notice.taskId ?: return
        // A push can be ahead of the phone's own copy: fetch the task first. Without a connection the button cannot
        // do anything for a task the phone has never seen.
        var task = backend.task(taskId)
        if (task == null) {
            val fetched = backend.refresh()
            task = backend.task(taskId)
            if (task == null) {
                // Could not ask the server: say so. Asked and still unknown: the task is gone, nothing to do.
                if (!fetched) again(notice, "offline")
                return
            }
        }
        // Ticked or deleted elsewhere meanwhile: the button has nothing left to do.
        if (task.done || task.deleted) return
        change()
    }

    private suspend fun server(notice: Notice, path: String) {
        when (val res = backend.post(path)) {
            is ApiResult.Ok -> board.cancel(notice)
            else -> failed(notice, res)
        }
        backend.refresh()
    }

    private suspend fun free(notice: Notice, taskId: String) {
        when (val res = backend.post("/api/tasks/$taskId/free")) {
            is ApiResult.Ok -> {
                val at = IsoTime.parse(res.obj?.text("remind_at"))
                val moved = notice.moved
                if (at == null || moved == null) board.cancel(notice)
                // The new time, in a notification that does not ring again.
                else board.show(Notice(tag = notice.tag, title = notice.title, body = moved.text.replace("{when}", whenText(at, moved)), taskId = taskId, silent = true, at = notice.at))
            }
            // No free moment: tap to open the task and pick a time yourself.
            is ApiResult.Refused -> if (res.status == 409) board.show(notice.copy(actions = emptyList(), url = "/?task=$taskId&when=1", silent = true)) else board.cancel(notice)
            else -> failed(notice, res)
        }
        backend.refresh()
    }

    private fun failed(notice: Notice, res: ApiResult) {
        when (res) {
            is ApiResult.Offline -> again(notice, "offline")
            is ApiResult.Unauthorized -> again(notice, "auth")
            is ApiResult.Failed -> again(notice, "server", res.status)
            // Another 4xx (the task or invitation is gone, it is someone else's): trying again will not help either.
            else -> board.cancel(notice)
        }
    }

    /** The notification again, saying what went wrong; without a login also without buttons. */
    private fun again(notice: Notice, kind: String, status: Int = 0) {
        val text = notice.failed[kind]?.replace("{status}", status.toString()) ?: fallback(kind, status)
        board.show(notice.copy(body = text ?: notice.body, actions = if (kind == "auth") emptyList() else notice.actions, silent = true))
    }

    companion object {
        /** "In 1 hour". */
        const val SNOOZE_MINUTES = 60

        /** The new time as the web app writes it ("Tue, 5 Mar, 14:30"), in the language and zone the server gave. */
        fun whenText(at: Instant, moved: Moved): String {
            val zone = try {
                ZoneId.of(moved.timeZone)
            } catch (_: Exception) {
                ZoneId.systemDefault()
            }
            val locale = Locale.forLanguageTag(moved.locale)
            return DateTimeFormatter.ofPattern(TaskTimes.shortDay(locale) + ", HH:mm", locale).withZone(zone).format(at)
        }
    }
}

/** A button of a notification was tapped. Works without the app being open; never opens a screen. */
class NoticeButtonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Notices.ACTION_BUTTON) return
        val notice = Notice.fromJson(intent.getStringExtra(Notices.EXTRA_NOTICE)) ?: return
        val kind = intent.getStringExtra(Notices.EXTRA_KIND) ?: return
        val core = TickCore.get(context)
        val pending = goAsync()
        // The work runs on its own; a button that asks the server may take a while. The next button does not wait for
        // that: the broadcast ends as soon as this one is stored, or a job keeps the app awake for it (Aftermath).
        val work = core.scope.launch { core.repository.forLogin { core.reminders.buttons.press(notice, kind) } }
        Aftermath.receive(core.context, { pending?.finish() }) {
            runBlocking {
                withTimeoutOrNull(BUDGET_MS) { work.join() }
                // Done and In 1 hour are stored now, but perhaps not sent yet; when this is over Android may stop the app.
                if (core.repository.syncState.first().waiting > 0) SyncJobs.scheduleFlush(core.context, soon = true)
                work.join()
            }
        }
    }

    private companion object {
        const val BUDGET_MS = 9_000L
    }
}
