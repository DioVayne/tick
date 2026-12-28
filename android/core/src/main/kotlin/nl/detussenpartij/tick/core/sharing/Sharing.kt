package nl.detussenpartij.tick.core.sharing

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.SessionLock
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.calendar.OnlineCall
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.sync.ServerPoints
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncRound
import nl.detussenpartij.tick.logic.TextCut
import java.net.URLEncoder

/**
 * What the phone knows about sharing besides the tasks and the lists themselves (those carry who they are shared
 * with: [TaskShare.of], [ListShare.of]).
 *
 * @property loaded the server has answered, now or in an earlier run of the app.
 * @property invites tasks others want to share with who is logged in, the newest first.
 * @property listInvites lists others want to share.
 * @property people the other accounts on this Tick, to pick from (on an open Tick: who you already share with).
 * @property sharedDone the completed top-level tasks of every shared list, for the block "Ticked off".
 */
data class SharingState(
    val loaded: Boolean = false,
    val invites: List<TaskInvite> = emptyList(),
    val listInvites: List<ListInvite> = emptyList(),
    val people: List<Person> = emptyList(),
    val sharedDone: List<Task> = emptyList(),
) {
    companion object {
        val NONE = SharingState()
    }
}

/** How an invitation to a task went ([Sharing.invite]). */
sealed interface Invited {
    /** The server did it. */
    data class Done(val change: Change) : Invited

    /**
     * The person joined this task already: giving them a copy of their own instead ends the sharing, so the server
     * wants a yes first. Nothing happened; ask, and invite again with `convert`.
     */
    data object Confirm : Invited

    /** No connection ([Online.Offline]) or the server said no ([Online.Refused], with its reason). */
    data class Failed(val why: Online) : Invited

    enum class Change {
        /** A new invitation went out. */
        SENT,

        /** The invitation that was waiting is now of the other form (`changed: "mode"`). */
        MODE,

        /** Someone who was on the shared task now has a copy of their own (`changed: "copy"`). */
        COPY,
    }
}

/**
 * Sharing tasks and lists with other people (the features `share` and `sharedlists`; public/share.js and
 * public/sharedlist.js). Get it with `TickRepository.sharing`.
 *
 * What is kept on the phone, so everything shows at once and without a connection: the waiting invitations, the
 * people to pick from and the completed tasks of the shared lists, as two named values of the store ([KEY] and
 * [DONE_KEY]) next to whose account they are. Who a task or a list is shared with comes with the task and the list
 * in the normal sync. Logging out removes all of it with the rest of the store.
 *
 * What works without a connection, as in the web app: taking a task on and letting it go ([claim]) and "notify me"
 * ([watch]); they are queued like any change of a task. Everything else here needs the server at that moment
 * (inviting, answering an invitation, removing someone, leaving, the list's own notifications): the answer is an
 * [Online], and without a connection nothing happened.
 */
class Sharing internal constructor(
    private val store: LocalStore,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    private val online: OnlineCall,
    private val edit: suspend (id: String, fields: JsonObject) -> Unit,
    private val renew: suspend (changedOnly: Boolean) -> Unit,
    private val me: () -> String?,
    private val settings: suspend () -> Unit,
) {
    /** What the phone has; a new value only when it really changed. */
    val state: Flow<SharingState> =
        combine(store.meta(KEY), store.meta(DONE_KEY), store.meta(Meta.OWNER)) { kept, done, owner -> latest(kept, done, owner) }.distinctUntilChanged().flowOn(io)

    private class Reading(val kept: String?, val done: String?, val owner: String?, val state: SharingState)

    @Volatile private var reading: Reading? = null

    /** [read], once for all who follow [state]: every screen and row that does has a flow of its own, and this can be a lot of text. */
    private fun latest(kept: String?, done: String?, owner: String?): SharingState = synchronized(this) {
        reading?.takeIf { it.owner == owner && it.kept == kept && it.done == done }?.state
            ?: read(kept, done, owner).also { reading = Reading(kept, done, owner, it) }
    }

    private val fetching = SessionLock()

    // While one of the changes below fetches everything itself, the round of the sync it starts does not fetch again.
    // Per login: who logs in meanwhile does get the invitations of their first round.
    @Volatile private var busy: SessionMark? = null

    /**
     * After a round of the sync that fetched the tasks: the invitations and what else is kept here, when what the
     * phone has is older than a moment (the web app fetches them with every load). `TickCore` calls this.
     */
    suspend fun afterRound(round: SyncRound) {
        if (round.result !is SyncResult.Ok || !round.parts.tasks || busy.let { it != null && it === SessionMark.pinned() }) return
        refresh(force = false)
    }

    /**
     * Fetches the invitations, the people and the completed tasks of the shared lists (`load` and `refreshInvites` in
     * store.js). Without [force] only what is older than a moment ([FRESH_MS]; the people: [PEOPLE_MS]). On a Tick
     * where nobody else has an account only the people are asked for, and rarely. Any failure leaves what the phone had.
     */
    suspend fun refresh(force: Boolean = true): Online = online.work { mark -> fetching.withLock(mark) { fetch(mark, force) } }

    private suspend fun fetch(mark: SessionMark, force: Boolean): Online {
        val now = clock()
        val before = store.read { tx -> tx.meta(Meta.OWNER)?.let { owner -> parse(tx.meta(KEY))?.takeIf { it.text("owner") == owner } } }
        val web = store.read { parse(it.meta(Meta.WEB_CONFIG)) }
        var people = before?.get("people") as? JsonArray
        var failed: Online? = null
        var peopleAt = before?.number("peopleAt")?.toLong() ?: 0L
        if (force || now - peopleAt >= PEOPLE_MS) {
            val res = get("/api/shares/people") { _, res -> people = res.array }
            if (res !is Online.Ok) failed = res
            // A server that refuses is not asked again every round; without a connection the next round tries again.
            if (res !is Online.Offline) peopleAt = now
        }
        var invites = before?.get("invites") as? JsonArray
        var listInvites = before?.get("listInvites") as? JsonArray
        var at = before?.number("at")?.toLong() ?: 0L
        // Nobody to share with and nothing shared: no invitation can exist either.
        val anyone = !people.isNullOrEmpty() || web?.flag("openSignup") == true || !invites.isNullOrEmpty() || !listInvites.isNullOrEmpty()
        if (failed == null && anyone && (force || now - at >= FRESH_MS)) {
            val a = get("/api/shares/incoming") { _, res -> invites = res.array }
            val b = get("/api/shared-lists/incoming") { _, res -> listInvites = res.array }
            failed = listOf(a, b).firstOrNull { it !is Online.Ok }
            if (store.read { tx -> tx.lists().any { it.shared } }) {
                val c = get("/api/tasks?shared_done=1") { on, res -> res.array?.let { keepDone(on, it) } }
                if (failed == null && c !is Online.Ok) failed = c
            } else {
                keepDone(mark, null)
            }
            if (failed == null) at = now
        }
        store.write(mark) { tx ->
            val owner = tx.meta(Meta.OWNER) ?: return@write
            val next = buildJsonObject {
                put("owner", owner)
                put("at", at)
                put("peopleAt", peopleAt)
                people?.let { put("people", it) }
                invites?.let { put("invites", it) }
                listInvites?.let { put("listInvites", it) }
            }
            // Nothing new and no moment that moved on: no write (a write wakes every reader).
            if (parse(tx.meta(KEY)) != next) tx.setMeta(KEY, next.toString())
        }
        return failed ?: Online.Ok()
    }

    // ---------- a shared task (feature `share`) ----------

    /**
     * Invites someone to the task [taskId] (the share dialog and `inviteToTask` in share.js: `POST /api/shares`):
     * [who] says who, see [ShareRules.who]. With [ShareMode.SHARED] it is one task for everyone on it, with
     * [ShareMode.COPY] the other gets a copy of their own; either way they accept it in their Tick first.
     *
     * Someone who is on the task already: a waiting invitation is changed into the other form ([Invited.Change.MODE]);
     * someone who joined a shared task only gets a copy instead after a yes ([convert]): without it the server
     * answers 428 and nothing happened ([Invited.Confirm]).
     */
    suspend fun invite(taskId: String, who: Pair<String, String>, mode: ShareMode = ShareMode.SHARED, convert: Boolean = false): Invited = online.work {
        val res = online("POST", "/api/shares", buildJsonObject {
            put("task_id", taskId)
            put("mode", mode.key)
            put(who.first, who.second)
            if (convert) put("convert", true)
        }) { answer ->
            when (answer.obj?.text("changed")) {
                "copy" -> Invited.Change.COPY
                "mode" -> Invited.Change.MODE
                else -> Invited.Change.SENT
            }.ordinal
        }
        when {
            res is Online.Ok -> {
                changed { res }
                Invited.Done(Invited.Change.entries[res.count])
            }
            res is Online.Refused && res.key == CONFIRM_KEY -> Invited.Confirm
            else -> {
                opened(res)
                Invited.Failed(res)
            }
        }
    }

    /** Accepts the invitation [inviteId] of a task (`POST /api/shares/<id>/accept`): the task is in Inbox from then on. */
    suspend fun accept(inviteId: String): Online = changed { online("POST", "/api/shares/${enc(inviteId)}/accept", EMPTY) { 1 } }

    /** Declines it: the invitation is gone and the sender sees that. */
    suspend fun decline(inviteId: String): Online = changed { online("POST", "/api/shares/${enc(inviteId)}/decline", EMPTY) { 1 } }

    /**
     * Ends the share [shareId] (`removeMember` in share.js: `DELETE /api/shares/<id>`): the owner removes someone (or
     * takes an invitation back), or someone else stops sharing the task, which then disappears from their lists.
     */
    suspend fun stop(shareId: String): Online = changed { online("DELETE", "/api/shares/${enc(shareId)}", null) { 1 } }

    /**
     * Reports something someone else shared (`POST /api/reports`, only on a public Tick; `report.js`): a task, a
     * list, an attachment or an invitation ([target]). The server works out who is reported, ends the sharing for the
     * reporter and keeps the report for the administrator. [reason] is one of [REPORT_REASONS], [note] at most [REPORT_NOTE] characters; with [block] that
     * person is blocked as well.
     */
    suspend fun report(target: ReportTarget, reason: String, note: String, block: Boolean): Online {
        if (reason !in REPORT_REASONS) return Online.Refused("err.report_reason", null)
        return changed {
            online("POST", "/api/reports", buildJsonObject {
                put(target.field, target.id)
                put("reason", reason)
                put("note", TextCut.to(note.trim(), REPORT_NOTE))
                put("block", block)
            }) { 1 }
        }
    }

    /** Blocks whoever is behind [target], without a report (`POST /api/blocks`): all sharing between the two stops. */
    suspend fun block(target: ReportTarget): Online = changed { online("POST", "/api/blocks", buildJsonObject { put(target.field, target.id) }) { 1 } }

    // ---------- a shared list (feature `sharedlists`) ----------

    /** Takes the task on ("I'll do it") or lets it go (`claim` in store.js). Queued: it shows at once, also offline. */
    suspend fun claim(taskId: String, on: Boolean) = edit(taskId, buildJsonObject { put("claimed", on) })

    /** "Notify me when this is ticked off" for one task of a shared list (`watchTask` in store.js). Queued. */
    suspend fun watch(taskId: String, on: Boolean) = edit(taskId, buildJsonObject { put("watch", on) })

    /**
     * Invites someone to the list [name] (`shareList` in store.js: `POST /api/shared-lists`); a list of your own
     * becomes a shared list with its first invitation.
     */
    suspend fun shareList(name: String, who: Pair<String, String>): Online = changed {
        online("POST", "/api/shared-lists", buildJsonObject {
            put("name", name)
            val id = store.read { tx -> if (ServerPoints.of(tx).listIds) tx.lists().firstOrNull { it.name == name }?.id else null }
            if (id != null) put(ServerPoints.ID, id)
            put(who.first, who.second)
        }) { 1 }.also { opened(it) }
    }

    /**
     * "Type the full e-mail address" is what only an open Tick says. When the phone still thinks that this one is closed,
     * it was opened within the last hour (an ordinary round fetches the settings once an hour): fetched again now, so
     * the fields ask for an address from here on. Nothing extra as long as the phone is right.
     */
    private suspend fun opened(res: Online) {
        if (res is Online.Refused && res.key == EMAIL_KEY && store.read { parse(it.meta(Meta.WEB_CONFIG)) }?.flag("openSignup") != true) settings()
    }

    /** Accepts the invitation to the shared list [listId] (`answerListInvite`): the list is among your lists from then on. */
    suspend fun acceptList(listId: String): Online = changed { online("POST", "/api/shared-lists/${enc(listId)}/accept", EMPTY) { 1 } }

    suspend fun declineList(listId: String): Online = changed { online("POST", "/api/shared-lists/${enc(listId)}/decline", EMPTY) { 1 } }

    /** The owner removes [userId] from the shared list [listId], or takes their invitation back (`removeListMember`). */
    suspend fun removeMember(listId: String, userId: String): Online =
        changed { online("DELETE", "/api/shared-lists/${enc(listId)}/members/${enc(userId)}", null) { 1 } }

    /** Leaves someone else's shared list (`leaveList`): the list and its tasks disappear on this account. */
    suspend fun leaveList(listId: String): Online = me()?.let { removeMember(listId, it) } ?: Online.Refused(null, null)

    /** A notification for every task that is ticked off in the shared list [listId], or none (`setListNotify`). */
    suspend fun setNotify(listId: String, on: Boolean): Online =
        changed(invites = false) { online("PATCH", "/api/shared-lists/${enc(listId)}/me", buildJsonObject { put("notify_done", on) }) { 1 } }

    // After something the server did: the tasks and the lists as they are now, and with [invites] the invitations.
    private suspend fun changed(invites: Boolean = true, ask: suspend () -> Online): Online = online.work { mark ->
        val res = ask()
        if (res !is Online.Ok) return@work res
        busy = mark
        try {
            renew(false)
        } finally {
            if (busy === mark) busy = null
        }
        if (invites) refresh(force = true)
        res
    }

    private suspend fun get(path: String, take: suspend (SessionMark, ApiResult.Ok) -> Unit): Online = online("GET", path, null) { take(this, it); 0 }

    /** The completed tasks [ids] (null: all) of the list [name] went to the trash ("Clear"): they are not in its block any more. */
    internal suspend fun cleared(mark: SessionMark, name: String, ids: Set<String>?) {
        store.write(mark) { tx ->
            val old = parse(tx.meta(DONE_KEY)) ?: return@write
            val tasks = old["tasks"] as? JsonArray ?: return@write
            val left = tasks.filter { t -> (t as? JsonObject)?.let { it.text("list") == name && (ids == null || it.text("id") in ids) } != true }
            if (left.size != tasks.size) tx.setMeta(DONE_KEY, JsonObject(old + ("tasks" to JsonArray(left))).toString())
        }
    }

    private suspend fun keepDone(mark: SessionMark, tasks: JsonArray?) {
        store.write(mark) { tx ->
            val owner = tx.meta(Meta.OWNER) ?: return@write
            val old = parse(tx.meta(DONE_KEY))
            if (tasks == null) {
                if (old != null) tx.setMeta(DONE_KEY, null)
                return@write
            }
            if (old?.text("owner") == owner && old["tasks"] == tasks) return@write
            tx.setMeta(DONE_KEY, buildJsonObject {
                put("owner", owner)
                put("tasks", tasks)
            }.toString())
        }
    }

    companion object {
        /** The named value of the store with the invitations and the people. */
        const val KEY = "sharing"

        /** The server's reason with a 428: the person is on the task, and wants a yes before they get a copy instead. */
        const val CONFIRM_KEY = "err.share_to_copy_confirm"
        private const val EMAIL_KEY = "err.share_email_needed"

        /** The named value with the completed tasks of the shared lists (large, and it changes at other moments). */
        const val DONE_KEY = "sharing.done"

        /** Why something is reported (`REASONS` in src/reports.ts), in the order of the dialog. */
        val REPORT_REASONS = listOf("spam", "inappropriate", "illegal", "other")

        /** A report's note is at most this long (`MAX_NOTE` in src/reports.ts). */
        const val REPORT_NOTE = 500

        /** The name under which `TickRepository.serverConfig` tells the features that there is someone to share with ([possible]). */
        const val FLAG = "sharing"

        /** Invitations this fresh are not fetched again by a round of the sync. */
        const val FRESH_MS = 20_000L

        /** How often the people on this Tick are asked for when nothing else asks (opening a picker does). */
        const val PEOPLE_MS = 60 * 60_000L

        private val EMPTY = JsonObject(emptyMap())

        private fun enc(part: String): String = URLEncoder.encode(part, "UTF-8").replace("+", "%20")

        /** What is kept as the screens use it; nothing when it is of another account than [owner]. */
        fun read(kept: String?, done: String?, owner: String?): SharingState {
            val o = parse(kept)?.takeIf { owner != null && it.text("owner") == owner } ?: return SharingState.NONE
            val tasks = parse(done)?.takeIf { it.text("owner") == owner }?.get("tasks") as? JsonArray
            return SharingState(
                loaded = o["people"] is JsonArray,
                invites = ShareRules.invites(o["invites"] as? JsonArray),
                listInvites = ShareRules.listInvites(o["listInvites"] as? JsonArray),
                people = ShareRules.people(o["people"] as? JsonArray),
                sharedDone = tasks.orEmpty().mapNotNull { (it as? JsonObject)?.let(Task::fromJson) },
            )
        }

        /**
         * Is there anyone to share with on this Tick, as far as the phone knows? The server has no switch for
         * sharing: a Tick with one account simply has nobody to pick (`GET /api/shares/people` is empty). True once
         * the server named someone, when an invitation waits, or on an open Tick (`openSignup` in `/config.js`), where
         * people are invited by their e-mail address. False until the server answered: the features `share` and
         * `sharedlists` stay away on a Tick for one person.
         *
         * @param kept the value under [KEY]; [web] the stored `/config.js`.
         */
        fun possible(kept: String?, web: String?, owner: String?): Boolean {
            val o = parse(kept)?.takeIf { owner != null && it.text("owner") == owner } ?: return false
            if (o["people"] !is JsonArray) return false
            return listOf("people", "invites", "listInvites").any { !(o[it] as? JsonArray).isNullOrEmpty() } || parse(web)?.flag("openSignup") == true
        }

        private fun parse(json: String?): JsonObject? = try {
            json?.let { TickJson.parseToJsonElement(it) as? JsonObject }
        } catch (_: Exception) {
            null
        }
    }
}
