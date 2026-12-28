package nl.detussenpartij.tick.core.sync

import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.store.OpType

/**
 * How the phone and the server stand, for a status line and for messages.
 *
 * @property lastSync when the tasks were last fetched from the server (ms), or null when never.
 * @property syncing a round is running now.
 * @property offline the last round got no answer: what is shown is the phone's own copy.
 * @property errorKey why the last round failed otherwise: the server's i18n key (`err.…`), or [LOAD_FAILED] when it
 *   gave none; null when the last round went well. [errorMessage] is the server's own text, if any, and [errorVars]
 *   what goes into the app's text for that key; [error] is the three together.
 * @property waiting changes made on this phone that the server does not have yet.
 * @property waitingSince when the oldest of those changes was made (ms); null when nothing waits. For a status line
 *   that only mentions waiting changes after a moment (the widget).
 * @property aside changes that left the queue without being sent: refused by the server, or failing again and again
 *   while everything else works. They are kept until the user tries again or drops them.
 * @property refreshFailed the user asked for a round (a refresh) and it found no connection, and none went well since.
 *   With battery saver on every round in the background is [offline], which is no news: the widget only says it for this
 *   one, for changes that wait, or when the list is old.
 */
data class SyncState(
    val lastSync: Long? = null,
    val syncing: Boolean = false,
    val offline: Boolean = false,
    val errorKey: String? = null,
    val errorMessage: String? = null,
    val waiting: Int = 0,
    val aside: List<AsideChange> = emptyList(),
    val waitingSince: Long? = null,
    val refreshFailed: Boolean = false,
    val errorVars: Map<String, String> = emptyMap(),
) {
    val error: ServerError get() = ServerError(errorKey, errorVars, errorMessage)

    /** Every change the server does not have: those that wait and those that were set aside. All of it is lost at a logout. */
    val unsent: Int get() = waiting + aside.size

    companion object {
        /** The i18n key (as in `public/i18n.js`) for "could not load", when the server gave no key of its own. */
        const val LOAD_FAILED = "store.load_failed"
    }
}

/**
 * A change that was set aside.
 *
 * @property seq its number: pass it to `TickRepository.retryAside` or `dropAside`.
 * @property title the title of the task it was about (for "… was not saved").
 * @property status the HTTP status that stopped it: 4xx = refused, 5xx = the server kept failing on it.
 * @property errorKey the server's i18n key for why, if it gave one; [message] is its text and [vars] what
 *   goes into the app's text for that key. [error] is the three together.
 */
data class AsideChange(
    val seq: Long,
    val type: OpType,
    val taskId: String,
    val title: String,
    val status: Int,
    val errorKey: String?,
    val message: String?,
    val at: Long,
    val vars: Map<String, String> = emptyMap(),
) {
    val error: ServerError get() = ServerError(errorKey, vars, message)
}

/** What a sync round fetches after it has sent the waiting changes. */
data class Parts(
    val tasks: Boolean = false,
    val lists: Boolean = false,
    val done: Boolean = false,
    val config: Boolean = false,
) {
    operator fun plus(other: Parts) = Parts(tasks || other.tasks, lists || other.lists, done || other.done, config || other.config)

    companion object {
        /** Only send what is waiting (and fetch what those changes touched). */
        val NONE = Parts()

        /** Opening the app, coming back to it, refresh: everything. */
        val ALL = Parts(tasks = true, lists = true, done = true, config = true)

        /** The periodic job in the background: one request. */
        val TASKS = Parts(tasks = true)

        /** After a change that can touch more than its own task (ticking, moving, deleting). */
        val CHANGED = Parts(tasks = true, lists = true, done = true)
    }
}

/** How a round ended. */
sealed interface SyncResult {
    data object Ok : SyncResult

    /** Nobody is logged in, or the login this round was for ended meanwhile. */
    data object NoAccount : SyncResult

    /** Not tried: an earlier round failed a moment ago and this one was not asked for by the user. */
    data object Skipped : SyncResult

    /** No connection; the changes wait. */
    data object Offline : SyncResult

    /** The key is no longer valid: the account was forgotten on this phone (what was not sent is kept for the same person). */
    data object Unauthorized : SyncResult

    /** The server failed (or a change keeps failing); tried again later. */
    data class Failed(val errorKey: String) : SyncResult
}
