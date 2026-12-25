package nl.detussenpartij.tick.core.tasklist

import nl.detussenpartij.tick.core.model.Task

/**
 * Which tasks a screen shows: Today, every open task, one list, or what was done recently. [arg] is the same thing as
 * text, for the back stack and `Navigator.open(Dest.TASKS, view.arg)`.
 */
sealed interface TaskView {
    val arg: String

    data object Today : TaskView {
        override val arg = "today"
    }

    data object All : TaskView {
        override val arg = "all"
    }

    data object Done : TaskView {
        override val arg = "done"
    }

    data class OneList(val name: String) : TaskView {
        override val arg: String get() = PREFIX + name
    }

    /** The list a task made in this view goes to: the list itself, otherwise Inbox (as the web app does). */
    val addList: String get() = (this as? OneList)?.name ?: Task.INBOX

    companion object {
        private const val PREFIX = "list:"
        val Inbox = OneList(Task.INBOX)

        /** The view behind [arg]; anything unknown (or nothing) is [All]. */
        fun parse(arg: String?): TaskView = when {
            arg == Today.arg -> Today
            arg == Done.arg -> Done
            arg != null && arg.startsWith(PREFIX) && arg.length > PREFIX.length -> OneList(arg.substring(PREFIX.length))
            else -> All
        }
    }
}
