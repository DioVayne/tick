package nl.detussenpartij.tick.core.tasklist

import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList

/**
 * What became of a list that a screen knows by its name, when it got another name or was deleted elsewhere (the web
 * app, another phone). A task that goes to a name no list has makes a list of that name, so whoever holds a name asks
 * here first. The id of a list stays the same, whatever it is called.
 */
object ListFollow {
    /**
     * Has the server said which lists there are? It gives each its id, Inbox too. Not in the first moments, not after
     * the server ended the login, and never on a server from before lists had ids: then a missing list says nothing.
     */
    fun read(lists: List<TaskList>): Boolean = lists.any { it.id != null }

    /**
     * How the list that was called [name] and has the id [id] (null: not known) is called now; null when it is gone.
     * A list that was made on this phone, or that a task here is still in, is among [lists] and stays, with or without an id.
     */
    fun now(lists: List<TaskList>, name: String, id: String?): String? {
        if (!read(lists)) return name
        if (id != null) lists.firstOrNull { it.id == id }?.let { return it.name }
        return name.takeIf { it == Task.INBOX || lists.any { list -> list.name == it } }
    }
}
