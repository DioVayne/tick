package nl.detussenpartij.tick.core.sync

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import java.text.Collator
import java.util.Locale

/**
 * The names of lists and what a change to a list does to the lists the phone keeps: ports of `normName`, `sameName`
 * and `findList` in `public/lists.js` and of the list part of `applyLocal` in `public/store.js` (there `extraLists`
 * and `serverLists`; here one table, in which a list made on this phone has no id yet).
 */
object ListRules {
    /** `tasks` in a list-delete: the tasks go to Inbox, or to the trash with the list. */
    const val TO_INBOX = "inbox"
    const val WITH_TASKS = "delete"

    /** The longest name the app lets you type (the `maxlength` of the web app's inputs). */
    const val MAX_NAME = 100

    /** A name as it is stored: without spaces around it, and Inbox when nothing is left (`normName`). */
    fun norm(name: String?): String = name.orEmpty().trim().ifEmpty { Task.INBOX }

    /** The same list name, capitals and spaces around it aside; an accent does count (`sameName`). */
    fun same(a: String, b: String): Boolean = COLLATOR.get()!!.compare(a.trim(), b.trim()) == 0

    /** The spelling of [name] that is already among [names], or null (`findList`). */
    fun find(names: Collection<String>, name: String): String? = names.firstOrNull { same(it, name) }

    /** The lists after the list change [op]; any other change leaves them as they are. */
    fun apply(lists: List<TaskList>, op: OutboxOp): List<TaskList> = when (op.type) {
        // Until the server gives it back with its id; knowing it twice is no problem.
        OpType.LIST_CREATE -> {
            val name = op.bodyJson.text("name")
            if (name == null || lists.any { it.name == name }) lists else lists + fresh(name)
        }
        // A list keeps existing under its new name, with its id (as on the server). Merging: the list that was there
        // keeps its own.
        OpType.LIST_RENAME -> {
            val from = op.bodyJson.text("from")
            val to = op.bodyJson.text("to")
            if (from == null || to == null || from == to) lists
            else {
                val merge = lists.any { it.name == to }
                lists.mapNotNull { if (it.name != from) it else if (merge) null else renamed(it, to) }
            }
        }
        OpType.LIST_DELETE -> op.bodyJson.text("name").let { name -> lists.filter { it.name != name } }
        else -> lists
    }

    private fun fresh(name: String): TaskList = TaskList.fromJson(TaskList.toJson(TaskList(name)))!!

    private fun renamed(list: TaskList, to: String): TaskList {
        val json = try {
            TickJson.parseToJsonElement(list.raw) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: TaskList.toJson(list)
        return TaskList.fromJson(JsonObject(json + ("name" to JsonPrimitive(to)))) ?: list.copy(name = to)
    }

    // A Collator is not safe to share between threads. SECONDARY: letters and accents count, capitals do not
    // (`sensitivity: 'accent'` in the web app).
    private val COLLATOR = object : ThreadLocal<Collator>() {
        override fun initialValue(): Collator = Collator.getInstance(Locale.ROOT).apply { strength = Collator.SECONDARY }
    }
}
