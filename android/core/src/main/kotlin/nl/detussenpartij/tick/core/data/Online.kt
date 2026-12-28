package nl.detussenpartij.tick.core.data

import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.ServerError

/**
 * How something ended that only the server can do right now (the trash, clearing done tasks): the web app does not
 * queue these either. The screen says [Offline] in the web app's words ("only available online") and says the
 * server's reason for [Refused].
 */
sealed interface Online {
    /** Done. [count] is how many tasks it touched, where the server says so. */
    data class Ok(val count: Int = 0) : Online

    /** No connection: nothing happened. */
    data object Offline : Online

    /** The server said no, or failed: why is in [error], which a screen puts into the words of the app. */
    data class Refused(val error: ServerError) : Online {
        constructor(key: String?, message: String?) : this(ServerError(key, message = message))

        /** It says nothing about what was asked, only that it did not work now (a server that failed, too much at once): the same may work later. */
        var passing: Boolean = false
            private set

        internal fun passing(yes: Boolean) = apply { passing = yes }

        /** The server's i18n key (`err.…`), when it gave one. */
        val key: String? get() = error.key
    }
}

/** The trash as the phone last saw it. [tasks] are the deleted tasks, the newest first, subtasks included. */
data class TrashState(val status: Status = Status.IDLE, val tasks: List<Task> = emptyList()) {
    enum class Status {
        /** Not fetched yet. */
        IDLE,
        LOADING,
        OK,

        /** No connection: [tasks] is what was fetched before, if anything. */
        OFFLINE,
        ERROR,
    }

    /** Without the task [id] and the subtasks that hang under it. */
    fun without(id: String): TrashState = copy(tasks = tasks.filter { it.id != id && it.parentId != id })
}

/** One answer to a search in the done tasks. */
sealed interface DoneSearch {
    /** [more]: the page was full, so there may be a next one. */
    data class Page(val tasks: List<Task>, val more: Boolean) : DoneSearch

    data object Offline : DoneSearch

    data object Failed : DoneSearch
}

/** Where a task lands when it is dragged between two others (`onEnd` in public/render.js). */
object Positions {
    /**
     * The position between the neighbours in the same part of the list (pinned or not, the subtasks of one task):
     * half-way between two, a step past the last, a step before the first. Null without a neighbour: nothing to do.
     */
    fun between(prev: Double?, next: Double?): Double? = when {
        prev != null && next != null -> (prev + next) / 2
        prev != null -> prev + TickRepository.STEP
        next != null -> next - TickRepository.STEP
        else -> null
    }
}
