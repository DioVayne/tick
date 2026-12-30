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

    /**
     * Searching; the argument is the view it was opened from (see `TaskView`): a list searches that list, Today only
     * Today. A line end and a text after it opens the search on that text.
     */
    const val SEARCH = "search"

    /** The trash: deleted tasks, to restore or delete for good. */
    const val TRASH = "trash"

    /** The page Tidy up, from `feature/manager`: a round of another feature stands in it. */
    const val MANAGER = "manager"

    /** Searching in the trash, by title; it lies over the trash as [SEARCH] lies over its list. */
    const val TRASH_SEARCH = "trash-search"

    /** The menu of a list (rename, move its tasks, clear what is done, delete), over the screen below; the argument is the list's name. */
    const val LIST_MENU = "list-menu"

    /** The list picker for one task, over the screen below; the argument is the task's id. Picking a list moves the task there. */
    const val PICK_LIST = "pick-list"

    /**
     * Who a list is shared with (invite, remove, leave, its notifications), over the screen below; the argument is the
     * list's name. The menu of a list offers it when a feature draws it.
     */
    const val LIST_SHARE = "list-share"

    /** The tasks others want to share with you, to accept or decline, over the screen below (a tap on such a notification). */
    const val SHARE_INVITES = "share-invites"

    /** The same for the lists others want to share with you. */
    const val LIST_INVITES = "list-invites"

    /**
     * Reporting something someone else shared, or blocking who did, over the screen below. The argument says what it
     * is about; it comes from `Reporting.arg`. Only a public Tick has reporting.
     */
    const val REPORT = "report"

    /** Logging in: what the shell shows while nobody is logged in. The argument is the address the build is fixed on, or empty. */
    const val LOGIN = "login"

    /** A page of the web app, by its id. */
    const val WEB = "web"
}
