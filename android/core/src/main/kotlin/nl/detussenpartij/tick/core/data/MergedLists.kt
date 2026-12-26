package nl.detussenpartij.tick.core.data

import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList

/**
 * [TickRepository.mergeLists] for everybody who follows the lists at once (the menu, the colours of the rows, the
 * widget, …). It goes through all tasks, so it is done once for the same tasks: the store gives everybody the very
 * same ones, and they are compared as such.
 */
internal class MergedLists(sessions: Sessions) {
    private class Merged(val server: List<TaskList>, val open: List<Task>, val done: List<Task>, val lists: List<TaskList>)

    private var last: Merged? = null

    init {
        // Never given for other tasks than it was made of, but no reason to keep them either.
        sessions.onEnd { synchronized(this) { last = null } }
    }

    @Synchronized
    fun of(server: List<TaskList>, open: List<Task>, done: List<Task>): List<TaskList> {
        val same = last?.takeIf { it.server === server && it.open === open && it.done === done }
        return (same ?: Merged(server, open, done, TickRepository.mergeLists(server, open, done)).also { last = it }).lists
    }
}
