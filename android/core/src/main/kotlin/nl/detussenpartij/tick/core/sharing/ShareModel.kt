package nl.detussenpartij.tick.core.sharing

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import java.time.Instant

/** Someone with an account on this Tick, as far as sharing shows them: an id and a name. */
data class Person(val id: String, val name: String) {
    companion object {
        fun of(o: JsonObject?): Person? = o?.let { Person(it.text("id") ?: return null, it.text("name").orEmpty()) }
    }
}

/**
 * Someone a task is shared with (`share.members` of a task in `GET /api/tasks`).
 *
 * @property shareId the id of the share itself: what `DELETE /api/shares/<id>` takes to remove them (or to leave).
 * @property accepted false while the invitation waits for an answer.
 */
data class ShareMember(val shareId: String, val userId: String, val name: String, val accepted: Boolean)

/**
 * With whom a task is shared (`share` of a task): its owner and the others, each with the state of their invitation.
 *
 * @property mine the task is of who is logged in: only the owner invites and removes people.
 */
data class TaskShare(val owner: Person, val mine: Boolean, val members: List<ShareMember>) {
    companion object {
        /** The `share` of [task], or null for a task that is not shared (a subtask never has one of its own). */
        fun of(task: Task): TaskShare? {
            val o = task.json.child("share") ?: return null
            val owner = Person.of(o.child("owner")) ?: return null
            val members = (o["members"] as? JsonArray).orEmpty().mapNotNull { el ->
                val m = el as? JsonObject ?: return@mapNotNull null
                ShareMember(m.text("share_id") ?: return@mapNotNull null, m.text("user_id").orEmpty(), m.text("name").orEmpty(), m.text("status") == "accepted")
            }
            return TaskShare(owner, o.flag("mine") == true, members)
        }
    }
}

/** A member of a shared list, the owner not included; [accepted] is false while the invitation waits. */
data class ListMember(val userId: String, val name: String, val accepted: Boolean)

/**
 * A shared list as its members see it (`shared` of a list in `GET /api/lists`).
 *
 * @property id the id of the shared list: what the routes under `/api/shared-lists/<id>` take.
 * @property mine the list is of who is logged in: only the owner invites and removes people, and deletes the list.
 * @property members the others; someone whose invitation waits is only told to the owner.
 * @property notifyDone a notification for every task that is ticked off in this list (a setting of each member).
 */
data class ListShare(val id: String, val mine: Boolean, val owner: Person, val members: List<ListMember>, val notifyDone: Boolean) {
    companion object {
        /** The `shared` of [list], or null for a list of your own that nobody was invited to. */
        fun of(list: TaskList?): ListShare? {
            val raw = list?.raw?.takeIf { list.shared && it.isNotEmpty() } ?: return null
            val o = try {
                (TickJson.parseToJsonElement(raw) as? JsonObject)?.child("shared")
            } catch (_: Exception) {
                null
            } ?: return null
            val members = (o["members"] as? JsonArray).orEmpty().mapNotNull { el ->
                val m = el as? JsonObject ?: return@mapNotNull null
                ListMember(m.text("user_id") ?: return@mapNotNull null, m.text("name").orEmpty(), m.text("status") == "accepted")
            }
            return ListShare(o.text("id") ?: return null, o.flag("mine") == true, Person.of(o.child("owner")) ?: return null, members, o.flag("notify_done") == true)
        }
    }
}

/**
 * A task someone wants to share with who is logged in, waiting for an answer (`GET /api/shares/incoming`).
 *
 * @property copy the sender offers a copy of their own instead of one task for both (`mode: "copy"`).
 */
data class TaskInvite(val id: String, val from: String, val title: String, val copy: Boolean)

/** A list someone wants to share, waiting for an answer (`GET /api/shared-lists/incoming`); [open] is its number of open tasks. */
data class ListInvite(val id: String, val from: String, val name: String, val open: Int)

/** Whose name a task of a shared list is on. */
sealed interface Claim {
    /** Nobody took it yet. */
    data object Free : Claim

    /** Who is logged in took it: a tap lets go. */
    data object Mine : Claim

    /** Someone else took it: only they tick it off. */
    data class Other(val name: String) : Claim
}

/** What the people on a shared task come to, for the mark on its row (`shareLabel` in public/trash.js). */
sealed interface ShareMark {
    val names: String

    /** "Shared with Alex, Sanne": for the owner the people who joined, for someone else the owner. */
    data class With(override val names: String) : ShareMark

    /** "Waiting for Alex": the owner's task, and nobody answered the invitation yet. */
    data class Waiting(override val names: String) : ShareMark
}

/** The rules of sharing that need no screen and no server: who is shown where, and what may be done (public/share.js, sharedlist.js, detail.js). */
object ShareRules {
    private fun has(task: Task, key: String) = task.json[key].let { it != null && it !is JsonNull }

    /** The task is in a shared list (`shared_list`): everyone in the list has it. */
    fun inSharedList(task: Task): Boolean = has(task, "shared_list")

    /**
     * The names in the sentence "Together with …" (`shareNames` in share.js): the owner on someone else's task, and
     * everyone else on it but who is logged in.
     */
    fun names(share: TaskShare, me: String?): List<String> =
        (if (share.mine) emptyList() else listOf(share.owner.name)) + share.members.filter { it.userId != me }.map { it.name }

    /**
     * The mark on a row (`shareLabel`): the owner sees who joined, or who the task waits for when nobody did yet;
     * someone else sees whose task it is. Null when there is nobody to name.
     */
    fun mark(share: TaskShare): ShareMark? {
        if (!share.mine) return ShareMark.With(share.owner.name)
        val joined = share.members.filter { it.accepted }
        if (joined.isNotEmpty()) return ShareMark.With(joined.joinToString(", ") { it.name })
        return share.members.takeIf { it.isNotEmpty() }?.let { ShareMark.Waiting(it.joinToString(", ") { m -> m.name }) }
    }

    /**
     * Does the line "Together with" belong to [task] (`shareShown` in detail.js)? Never on a subtask; on a completed
     * task only when it is shared. A task in a shared list is shared through its list (the web app offers a copy
     * there, which this app does not send): no line.
     */
    fun shareShown(task: Task): Boolean = task.parentId == null && !inSharedList(task) && (has(task, "share") || !task.done)

    /** May who is logged in invite and remove people on [task]? Only its owner: a task that is not shared yet is your own. */
    fun owner(task: Task): Boolean = TaskShare.of(task)?.mine ?: true

    /**
     * Whose name [task] is on (`claimControl` in sharedlist.js), or null where taking a task on does not exist: only
     * an open top-level task of a shared list can be taken.
     */
    fun claim(task: Task, me: String?): Claim? {
        if (!inSharedList(task) || task.parentId != null || task.done) return null
        val by = task.json.child("claimed_by") ?: return Claim.Free
        return if (by.text("id") == me) Claim.Mine else Claim.Other(by.text("name").orEmpty())
    }

    /**
     * Whose name keeps who is logged in from ticking [task] (`claimedByOther` in store.js): the name on the task
     * itself or, for a subtask, on its [parent]. Null when it is on nobody's name or on your own.
     */
    fun lockedBy(task: Task, parent: Task?, me: String?): String? {
        val by = task.json.child("claimed_by") ?: parent?.json?.child("claimed_by") ?: return null
        return if (by.text("id") == me) null else by.text("name").orEmpty()
    }

    /**
     * Can [task] have its own "notify me when this is ticked off" (`watchable` in detail.js)? An open top-level task
     * of a shared list, unless the list already notifies for every task ([listNotifies]).
     */
    fun watchable(task: Task, listNotifies: Boolean): Boolean = !task.done && task.parentId == null && inSharedList(task) && !listNotifies

    /** Is "notify me" on for [task]? */
    fun watched(task: Task): Boolean = task.json.flag("watch") == true

    /** Who ticked [task] off in a shared list and when (`done_by`, `done_at`), for "Sanne · Tue 3 Nov, 11:12". */
    fun doneBy(task: Task): Pair<String?, Instant?> = task.json.child("done_by")?.text("name") to IsoTime.parse(task.json.text("done_at"))

    /**
     * The completed tasks of the shared list [name] for its block "Ticked off" (`doneInList` in store.js): what the
     * server gave ([sharedDone], top-level tasks of every shared list) and what was ticked on this phone since
     * ([recentlyDone]), without what is open again ([openIds]); the newest first.
     */
    fun doneInList(name: String, sharedDone: List<Task>, recentlyDone: List<Task>, openIds: Set<String>): List<Task> {
        val byId = LinkedHashMap<String, Task>()
        for (t in sharedDone) if (t.list == name && t.parentId == null) byId[t.id] = t
        for (t in recentlyDone) if (t.list == name && t.parentId == null && t.done && !t.deleted && (inSharedList(t) || t.id in byId)) byId[t.id] = t
        return byId.values.filter { it.id !in openIds && it.done && !it.deleted }.sortedByDescending { it.json.text("done_at").orEmpty() }
    }

    /** The people to offer for an invitation: everyone on this Tick ([people]) who is not on it yet ([taken], ids). */
    fun offer(people: List<Person>, taken: Collection<String>): List<Person> = people.filter { it.id !in taken }

    /**
     * What `POST /api/shares` and `POST /api/shared-lists` take to say who: a person picked from the list by id
     * (`to_user`), or what was typed, a name or an e-mail address (`to`).
     */
    fun who(person: Person?, typed: String): Pair<String, String>? = when {
        typed.isNotBlank() -> "to" to typed.trim()
        person != null -> "to_user" to person.id
        else -> null
    }

    internal fun invites(a: JsonArray?): List<TaskInvite> = a.orEmpty().mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        TaskInvite(o.text("id") ?: return@mapNotNull null, o.child("from")?.text("name").orEmpty(), o.child("task")?.text("title").orEmpty(), o.text("mode") == "copy")
    }

    internal fun listInvites(a: JsonArray?): List<ListInvite> = a.orEmpty().mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        ListInvite(o.text("id") ?: return@mapNotNull null, o.child("from")?.text("name").orEmpty(), o.text("name").orEmpty(), o.number("open")?.toInt() ?: 0)
    }

    internal fun people(a: JsonArray?): List<Person> = a.orEmpty().mapNotNull { Person.of(it as? JsonObject) }
}
