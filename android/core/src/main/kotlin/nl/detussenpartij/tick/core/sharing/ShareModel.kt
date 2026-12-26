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
import nl.detussenpartij.tick.logic.Markdown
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

/** How a task goes to someone else (`mode` of `POST /api/shares`). */
enum class ShareMode(val key: String) {
    /** One task for everyone on it: done is done for all. */
    SHARED("shared"),

    /** Everyone their own copy; you see how far the others are. */
    COPY("copy"),
}

/**
 * Someone else's copy of a task, as far as you may see it (`copies.members` of a task): never what is in it, only
 * that it is done and how far it is.
 *
 * @property progress how far, 0 to 1; null when there is nothing to count (no subtasks, no checklist).
 */
data class CopyMember(val name: String, val done: Boolean, val doneAt: Instant?, val progress: Double?)

/**
 * The copies of a task (`copies` of a top-level task in `GET /api/tasks`, src/copies.ts): everyone has a task of their
 * own, and sees of the others only the name, done and how far.
 *
 * @property members the others who took their copy.
 * @property pending the names of who was offered a copy and did not answer yet.
 * @property selfTotal how many subtasks your own copy has, completed ones included (the phone only keeps the open ones).
 * @property from who sent you this copy; null on a task you sent copies of yourself.
 */
data class Copies(val members: List<CopyMember>, val pending: List<String>, val selfTotal: Int, val from: String?) {
    companion object {
        // The JSON is only read for a task that has the field at all.
        private const val FIELD = "\"copies\":{"

        /** The `copies` of [task], or null: a subtask never has them, and most tasks are nobody's copy. */
        fun of(task: Task): Copies? {
            if (task.parentId != null || FIELD !in task.raw) return null
            val o = task.json.child("copies") ?: return null
            val members = (o["members"] as? JsonArray).orEmpty().mapNotNull { el ->
                val m = el as? JsonObject ?: return@mapNotNull null
                CopyMember(m.text("name").orEmpty(), m.flag("done") == true, IsoTime.parse(m.text("done_at")), m.number("progress"))
            }
            val pending = (o["pending"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("name") }
            return Copies(members, pending, o.child("self")?.number("total")?.toInt() ?: 0, o.text("from")?.takeIf { it.isNotBlank() })
        }
    }
}

/** How someone is on a task already (`currentShare` in public/share.js): in which form, and whether they said yes. */
data class CurrentShare(val mode: ShareMode, val accepted: Boolean)

/** What the mark of the copies on a row says (`copyLabel` in public/copies.js). */
sealed interface CopyMark {
    /** "Copy, also with Alex": who took theirs. */
    data class With(val names: String) : CopyMark

    /** "Copy, waiting for Alex": nobody took theirs yet. An empty name: "…", as the web app writes it. */
    data class Waiting(val names: String) : CopyMark

    /** "Copy, also with Alex; waiting for Sanne". */
    data class Both(val names: String, val waiting: String) : CopyMark
}

/** The sentence of the line "Copies" in a task (`copyHeading` in public/copies.js). */
sealed interface CopyHeading {
    /** "Copy from Alex": a copy you were sent. */
    data class From(val name: String) : CopyHeading

    /** "Copy sent to Alex, Sanne": a task of your own that you sent copies of. */
    data class SentTo(val names: String) : CopyHeading

    /** "Copies": someone on a shared task that has copies. */
    data object Plain : CopyHeading
}

/** The rules of the copies of a task that need no screen and no server (public/copies.js and `currentShare` in share.js). */
object CopyRules {
    /**
     * How the person with this [id] or [name] is on [task] already, or null (`currentShare`): shared and waiting are
     * in the task's `share` (with ids), copies in `copies` (names only, or the e-mail address on an open Tick).
     */
    fun current(task: Task, id: String?, name: String): CurrentShare? {
        fun same(n: String) = n.trim().equals(name.trim(), ignoreCase = true)
        val share = TaskShare.of(task)?.takeIf { it.mine }
        share?.members?.firstOrNull { (id != null && it.userId == id) || same(it.name) }?.let { return CurrentShare(ShareMode.SHARED, it.accepted) }
        val copies = Copies.of(task) ?: return null
        if (copies.pending.any(::same)) return CurrentShare(ShareMode.COPY, accepted = false)
        if (copies.members.any { same(it.name) }) return CurrentShare(ShareMode.COPY, accepted = true)
        return null
    }

    /**
     * The form that stands ready for someone who is on the task already ([current]), as the share dialog of the web
     * app chooses it: the other one. Null when there is nothing to change: nobody yet, or a copy that was taken (a
     * copy of their own is not shared again; they delete it first).
     */
    fun other(current: CurrentShare?): ShareMode? = when {
        current == null || (current.mode == ShareMode.COPY && current.accepted) -> null
        current.mode == ShareMode.SHARED -> ShareMode.COPY
        else -> ShareMode.SHARED
    }

    /**
     * The people a tap can do something for when sending [task] in the form [mode]: everyone on this Tick ([people])
     * but who has the task in that form already, or took a copy (the server refuses those: `err.share_exists`,
     * `err.copy_exists`). Someone on it in the other form is offered: a tap changes their invitation, or gives them
     * a copy instead ([other]). [inList]: the ids of who is in the task's shared list; they have the task already.
     */
    fun offer(people: List<Person>, task: Task, mode: ShareMode, inList: Collection<String> = emptyList()): List<Person> = people.filter { p ->
        if (p.id in inList) return@filter false
        val now = current(task, p.id, p.name)
        now == null || other(now) == mode
    }

    /**
     * How far, in quarters of a hundred (`amount`): 0, 25, 50 or 75. A little counts as a quarter already, and
     * "done" is never said from the progress alone (the copy says so itself).
     */
    fun quarter(progress: Double): Int = if (progress > 0 && progress < 0.125) 25 else minOf(75, Math.floor(progress * 4 + 0.5).toInt() * 25)

    /** The mark on a row (`copyLabel`). */
    fun mark(copies: Copies): CopyMark {
        val names = copies.members.joinToString(", ") { it.name }
        val waiting = copies.pending.joinToString(", ")
        return when {
            names.isNotEmpty() && waiting.isNotEmpty() -> CopyMark.Both(names, waiting)
            names.isNotEmpty() -> CopyMark.With(names)
            else -> CopyMark.Waiting(waiting.ifEmpty { "…" })
        }
    }

    /** The sentence of the line in a task (`copyHeading`); [share] is the task's own share, if it is shared too. */
    fun heading(copies: Copies, share: TaskShare?): CopyHeading {
        copies.from?.let { return CopyHeading.From(it) }
        val names = (copies.members.map { it.name } + copies.pending).joinToString(", ")
        return if ((share == null || share.mine) && names.isNotEmpty()) CopyHeading.SentTo(names) else CopyHeading.Plain
    }

    /**
     * How far your own copy is, 0 to 1, or null when there is nothing to count (`ownProgress`): the checklist items
     * of the [description] and the subtasks. The phone keeps only the open subtasks ([openKids]); how many there are
     * in all comes from the server ([Copies.selfTotal]), so a subtask ticked here counts at once.
     */
    fun ownProgress(description: String, selfTotal: Int, openKids: Int): Double? {
        val list = Markdown.countTasks(description)
        val total = maxOf(selfTotal, openKids)
        val all = list.total + total
        return if (all == 0) null else (list.done + total - openKids).toDouble() / all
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
     * task only when it is shared. A task in a shared list is shared through its list: there only the owner of the
     * list has the line, to send someone a copy ([listMine]: the list is a shared list of who is logged in; null: the
     * app does not know the list).
     */
    fun shareShown(task: Task, listMine: Boolean? = null): Boolean = when {
        task.parentId != null -> false
        inSharedList(task) -> listMine == true && !task.done
        else -> has(task, "share") || !task.done
    }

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

    /** Who ticked [task] off in a shared list and when (`done_by`, `done_at`), for "Sanne · Tue, 3 Nov, 11:12". */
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

/**
 * What is reported (`openReportDialog` in public/report.js): the server only hears which thing it is, never who made
 * it; that it looks up itself.
 *
 * @property field the name of the id in the request.
 */
data class ReportTarget(val field: String, val id: String) {
    companion object {
        /** A task someone shared with you, or put in a list you share. */
        fun task(id: String) = ReportTarget("task_id", id)

        /** A photo or file someone else added to a shared task. */
        fun attachment(id: String) = ReportTarget("attachment_id", id)

        /** A list of someone else: one you are in ([ListShare.id]) or are invited to ([ListInvite.id]). */
        fun list(id: String) = ReportTarget("list_id", id)

        /** An invitation to a task that waits for an answer ([TaskInvite.id]). */
        fun invite(id: String) = ReportTarget("share_id", id)
    }
}

/** What can be reported (public/report.js); that this Tick takes reports at all is asked apart. */
object ReportRules {
    /**
     * Is an attachment by [by] on the task [top] someone else's, in a task that is really shared (`reportableAttachment`)?
     * [top] is the task itself, or for a subtask the task above it. [sharedLists] are the names of the shared lists.
     */
    fun attachment(top: Task?, by: String?, me: String?, sharedLists: Collection<String>): Boolean {
        if (top == null || by.isNullOrEmpty() || by == me) return false
        if (ShareRules.inSharedList(top) && top.list in sharedLists) return true
        val share = TaskShare.of(top) ?: return false
        return !share.mine || share.members.any { it.accepted }
    }

    /** Can this shared list be reported? Every one but your own (`report.list_menu` in public/listmenu.js). */
    fun list(share: ListShare?): Boolean = share != null && !share.mine
}
