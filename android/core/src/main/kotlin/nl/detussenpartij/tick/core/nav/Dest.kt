package nl.detussenpartij.tick.core.nav

/**
 * The ids of the screens that more than one part of the app opens. A feature does not import another feature, so what
 * they agree on is here: the feature that draws a screen registers a
 * [nl.detussenpartij.tick.core.feature.Destination] under the id, and everyone else opens it by that id through the
 * [Navigator]. An id nobody registered opens nothing.
 */
object Dest {
    /** The Today screen. */
    const val TODAY = "today"

    /** A list of tasks; the argument says which one, see [nl.detussenpartij.tick.core.tasklist.TaskView]. */
    const val TASKS = "tasks"

    /** The sheet for a new task, drawn over the screen below; the argument is the view it was opened from. */
    const val ADD = "add"

    /** One task with everything about it; the argument is the task's id. */
    const val TASK = "task"

    const val SETTINGS = "settings"

    /** Logging in: what the shell shows while nobody is logged in. The argument is the address the build is fixed on, or empty. */
    const val LOGIN = "login"
}
