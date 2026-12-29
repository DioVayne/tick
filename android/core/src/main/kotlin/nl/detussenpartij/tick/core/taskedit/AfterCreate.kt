package nl.detussenpartij.tick.core.taskedit

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.sync.Aftermath
import nl.detussenpartij.tick.core.sync.SyncResult

/**
 * What a feature does with a new task once the server has it, as `afterCreate` in public/composer.js does for
 * sharing, Home Assistant triggers and attachments: things that are not fields of the task but calls of their own.
 *
 * The line of the feature keeps its choice in the composer's draft under a name that starts with `@`
 * (`LocalTimelineScope.current.put("@hatrigger", ids)`). Such a field is **not** sent with the task: Save puts it in the
 * phone's store together with the task ([LaterChoices]), and [AfterCreates] hands it to the feature that names it here,
 * once the task is on the server. The feature's object implements this next to `Feature`.
 *
 * What is added to a task that is there already goes the same way ([AfterCreates.add]): files, which may take long and
 * must not be lost.
 */
interface AfterCreate {
    /** The name of the draft field this feature reads, with the `@` in front. */
    val draftField: String

    /**
     * The task [taskId] was made on the phone; the server may not have it for a long time. What can be done without the
     * server so that [value] still works then. Gives what is to be kept, or null when there is nothing (more) to do. The
     * app can be ended half-way: then it is asked again with the same value. Of parts that were added later, only those.
     */
    suspend fun made(context: Context, repo: TickRepository, taskId: String, value: JsonElement): JsonElement? = value

    /**
     * The task is on the server: do the call, tell the user when it can not be done, and say how it ended. Not on the main
     * thread (always). [Later.again]: it was sent before and nobody knows how that ended, so look first whether the server
     * has it: nothing may happen twice.
     */
    suspend fun send(context: Context, repo: TickRepository, later: Later): Sent

    // ---------- one thing of it that is taken back ----------

    /** What tells one part of the choice ([LaterChoice.parts]) from the others, the same before and after [made]. */
    fun key(part: JsonElement): String = (part as? JsonPrimitive)?.content.orEmpty()

    /**
     * [send] sends the parts one after the other and asks [Later.begin] before each, so one that did not go yet can
     * still be taken back. Otherwise everything counts as on its way from the moment [send] is called.
     */
    val oneByOne: Boolean get() = false

    /** [part] is not sent (any more): what the phone kept for it goes. Asked again when the app was ended half-way. */
    suspend fun forget(context: Context, repo: TickRepository, taskId: String, part: JsonElement) = Unit

    /**
     * [part] was taken back after it was on its way, and nobody knows whether it arrived: ask the server. Null: that
     * could not be told now. Nothing is undone there: what the task has may have come from somewhere else.
     */
    suspend fun there(context: Context, repo: TickRepository, taskId: String, part: JsonElement): There? = There.MAYBE

    /** What the person hears when [part] was taken back too late. */
    suspend fun tooLate(context: Context, repo: TickRepository, part: JsonElement, there: There): String = ""

    /** How [part] is shown in the task while it waits; null: not at all, because [task] shows it already. */
    @Composable
    fun waiting(task: Task, part: JsonElement): Waiting? = null

    /** What [part] is called, when it does not say so itself: kept with it, for when nobody knows any more. */
    suspend fun nameOf(repo: TickRepository, part: JsonElement): String? = null

    /** What or whom a line is about that says that [part] could not be done; [name] as in [nameOf]. Null: [task] has it after all. */
    @Composable
    fun refused(task: Task, part: JsonElement, name: String?): Waiting? = waiting(task, part)

    /**
     * [part] is shown by the feature itself, in its own block of the task, because it was added there. Everything else that
     * waits stands together; so does this while the feature is off, and has no block.
     */
    fun inOwnBlock(part: JsonElement): Boolean = false

    /** Does the server have something that was taken back? */
    enum class There { YES, NO, MAYBE }

    /** How [send] ended. */
    enum class Sent {
        /** The server has it, or it cannot be done and the person knows. */
        DONE,

        /** No connection: once more later. */
        OFFLINE,

        /** The server failed (not: said no): once more later, but not for ever ([Later.last]). */
        TROUBLE,

        /** The server got it before and is still busy with it: once more later, however often. It is never a no. */
        BUSY,

        /** The server said no and nobody is there to hear it: once more when somebody is. */
        REFUSED,
    }
}

/**
 * One thing that waits for the server, as its task shows it.
 *
 * @property name what it is, also for a screen reader.
 * @property progress how far it is on its way (0 to 1), for what takes long.
 * @property only it is nowhere else (a photo that was just taken): taking it back asks first.
 * @property picture stands in the place of the [icon].
 */
class Waiting(val name: String, val icon: ImageVector, val tint: Color, val progress: Float? = null, val only: Boolean = false, val picture: (@Composable () -> Unit)? = null)

/**
 * One try to carry out what was chosen for the task [taskId].
 *
 * @property seen somebody is there to read what is said.
 * @property known the phone has the task. When it does not, it is gone (deleted for good somewhere, or never made).
 * @property last the server failed so often that this is the end of it: say why, as when it says no.
 */
class Later(
    val taskId: String,
    val value: JsonElement,
    val again: Boolean = false,
    val seen: Boolean = true,
    val known: Boolean = true,
    val last: Boolean = false,
    private val steps: Steps? = null,
) {
    /** What happens to one part, written down in the phone's store. */
    interface Steps {
        suspend fun begin(part: JsonElement): Boolean
        suspend fun replace(part: JsonElement, by: JsonElement)
        suspend fun done(part: JsonElement, arrived: Boolean)
        suspend fun refused(parts: List<JsonElement>, why: ServerError, again: Boolean)
    }

    /** [part] goes to the server now ([AfterCreate.oneByOne]). False: it does not, it was taken back. */
    suspend fun begin(part: JsonElement): Boolean = steps?.begin(part) ?: true

    /** From now on [part] is kept as [by]. */
    suspend fun replace(part: JsonElement, by: JsonElement) { steps?.replace(part, by) }

    /** Nothing is left to do for [part]: it [arrived], or it cannot be done and the person knows. */
    suspend fun done(part: JsonElement, arrived: Boolean) { steps?.done(part, arrived) }

    /** [parts] cannot be done, because of [why]: they stay with the task as lines that say so. [again]: asking again can help. */
    suspend fun stays(parts: List<JsonElement>, why: ServerError, again: Boolean = false) { steps?.refused(parts, why, again) }

    /** [parts] cannot be done: [say] why once, as [refused], and leave it with the task ([stays]). */
    suspend fun notDone(parts: List<JsonElement>, why: ServerError, again: Boolean = false, say: () -> Unit): AfterCreate.Sent {
        if (known && seen) stays(parts, why, again)
        return refused(say = say)
    }

    /** It cannot be done: [say] why, once. For a new task that is gone nobody has to know; unless [always]. */
    fun refused(always: Boolean = false, say: () -> Unit): AfterCreate.Sent = when {
        !known && !always -> AfterCreate.Sent.DONE
        !seen -> AfterCreate.Sent.REFUSED
        else -> {
            say()
            AfterCreate.Sent.DONE
        }
    }
}

/**
 * Carries out what was chosen for new tasks ([LaterChoices]) with the [AfterCreate]s: right after Save ([run]), and what
 * is left of it (no connection, a server that failed, an app that was ended) after every round that went well
 * ([afterRound]). All of it is work for the login that made the task: when that ends, nothing more is asked or sent.
 *
 * Every choice is written down as tried before it is sent, and goes when the server has it. So a choice that was on its
 * way when the app was ended is looked up first, and nothing is done twice.
 *
 * What still waits can be taken back, part by part ([withdraw]). A part that never went is gone at once, also without a
 * connection. Of one that went, or is going, the server may have it: then the wish is stored, it is not sent again, and
 * the next good round looks whether it is there. If so the person hears that it was sent already; it is never undone
 * from here.
 */
object AfterCreates {
    /** A draft field with this in front waits for [AfterCreate] instead of going to the server with the task. */
    const val PREFIX = "@"

    /** So often the server may fail before it counts as a no: about three days. */
    const val MOST_FAILS = 20

    /**
     * The task [taskId] was just made: as `afterCreate` in composer.js, first a round with the server, so the task is
     * there. What could not be done yet follows by itself, and [onWaits] says so.
     */
    suspend fun run(context: Context, repo: TickRepository, taskId: String, features: List<AfterCreate>, onWaits: () -> Unit) = repo.sessions.work { mark ->
        val fields = features.map { it.draftField }
        suspend fun left() = repo.later.all().filter { it.task == taskId && it.field in fields }
        if (left().isEmpty()) return@work
        now(context, repo, taskId, features, mark)
        // A task the server did not want is told as such.
        if (mark.live && left().isNotEmpty() && !repo.later.setAside(taskId)) onWaits()
    }

    /**
     * [parts] were added to the task [taskId], that is there already: written down first, so they get there however soon
     * the app ends, and then as [run]. What was waiting for the task gets another try with them.
     */
    suspend fun add(context: Context, repo: TickRepository, taskId: String, feature: AfterCreate, parts: List<JsonElement>, onWaits: () -> Unit) = repo.sessions.work { mark ->
        if (parts.isEmpty() || !repo.later.add(mark, taskId, feature.draftField, parts, feature::key)) return@work
        now(context, repo, taskId, listOf(feature), mark)
        val added = parts.map(feature::key)
        val waits = repo.later.all().filter { it.task == taskId && it.field == feature.draftField }.any { c -> c.parts.any { feature.key(it).let { key -> key in added && key !in c.withdrawn } } }
        if (mark.live && waits && !repo.later.setAside(taskId)) onWaits()
    }

    // Somebody is there and has just chosen something for the task: a round with the server, and then that.
    private suspend fun now(context: Context, repo: TickRepository, taskId: String, features: List<AfterCreate>, mark: SessionMark) {
        repo.later.justMade(mark, taskId)
        awake(context, repo) {
            ready(context, repo, features, mark)
            val turn = repo.later.turn(mark)
            // Held from here: the round tells afterRound, which leaves it to this.
            turn.busy.withLock {
                if (repo.refresh() == SyncResult.Ok) carryOut(context, repo, features, mark, turn)
            }
            carryOutIfAsked(context, repo, features, mark)
        }
    }

    /** A round went well: does what waits and is due, in [scope]. Costs one look at the store when nothing waits. */
    suspend fun afterRound(context: Context, repo: TickRepository, features: () -> List<AfterCreate>, scope: CoroutineScope) = repo.sessions.work { mark ->
        val now = repo.now()
        repo.later.sweep(mark, now)
        if (repo.later.all().none { it.isDue(now) || it.withdrawn.isNotEmpty() }) return@work repo.later.askSoon(now)
        scope.launch(mark) {
            repo.later.turn(mark).again = true
            awake(context, repo) { carryOutIfAsked(context, repo, features(), mark) }
        }
    }

    /** Carries out what waits and is due, and returns when that is over, whoever did it. Only of use after a round that went well. */
    suspend fun rest(context: Context, repo: TickRepository, features: List<AfterCreate>) = repo.sessions.work { mark ->
        val turn = repo.later.turn(mark)
        turn.busy.withLock { carryOut(context, repo, features, mark, turn) }
        carryOutIfAsked(context, repo, features, mark)
    }

    /** The person takes [part] of what waits for [taskId] back. [onGone]: it did not wait any more, it was sent or refused a moment ago. */
    suspend fun withdraw(context: Context, repo: TickRepository, taskId: String, feature: AfterCreate, part: JsonElement, onGone: () -> Unit) = repo.sessions.work { mark ->
        val key = feature.key(part)
        if (repo.later.withdraw(mark, taskId, feature.draftField, key, feature::key) == null) {
            if (mark.live) onGone()
            return@work
        }
        clear(context, repo, listOf(feature), mark)
        // It was on its way: the round looks whether the server has it. Without a connection the next one does.
        if (repo.later.all().any { it.task == taskId && it.field == feature.draftField && key in it.withdrawn }) repo.refresh()
    }

    /** The server has [part] after all, as was found out in the task itself: it does not wait any more, and nobody has to hear so. */
    suspend fun settled(context: Context, repo: TickRepository, taskId: String, feature: AfterCreate, part: JsonElement) = repo.sessions.work { mark ->
        remove(context, repo, feature, taskId, part, mark)
    }

    /** "Send again" for everything that waits for [taskId]. */
    suspend fun again(repo: TickRepository, taskId: String) = repo.sessions.work { mark ->
        repo.later.hurry(mark, taskId)
        repo.refresh()
    }

    /** "Send again" for what could not be done for [taskId], where that can help. */
    suspend fun retry(repo: TickRepository, taskId: String, feature: AfterCreate) = repo.sessions.work { mark ->
        repo.later.retry(mark, taskId, feature.draftField, feature::key)
        repo.refresh()
    }

    // What was taken back and never went to the server. Its files go before the store forgets it: the app can be ended.
    private suspend fun clear(context: Context, repo: TickRepository, features: List<AfterCreate>, mark: SessionMark) = repo.later.turn(mark).readying.withLock {
        for (choice in repo.later.all()) {
            val feature = features.firstOrNull { it.draftField == choice.field } ?: continue
            for (part in choice.parts) {
                val key = feature.key(part)
                if (key in choice.withdrawn && key !in choice.begun) remove(context, repo, feature, choice.task, part, mark)
            }
        }
    }

    private suspend fun remove(context: Context, repo: TickRepository, feature: AfterCreate, taskId: String, part: JsonElement, mark: SessionMark) {
        quietly(Unit) { feature.forget(context, repo, taskId, part) }
        val key = feature.key(part)
        repo.later.change(mark, taskId, feature.draftField) { c -> c.only({ feature.key(it) != key }, feature::key) }
    }

    // What was taken back after it went. [looked]: once in a turn is enough. Nothing is under way meanwhile: the turn is held.
    private suspend fun look(context: Context, repo: TickRepository, features: List<AfterCreate>, mark: SessionMark, looked: MutableSet<Any>) {
        val late = ArrayList<String>()
        for (choice in repo.later.all().filter { it.withdrawn.isNotEmpty() }) {
            val feature = features.firstOrNull { it.draftField == choice.field } ?: continue
            if (repo.later.creating(choice.task) || repo.task(choice.task)?.deleted == true) continue
            for (part in choice.parts) {
                val key = feature.key(part)
                if (key !in choice.withdrawn || key !in choice.begun) continue
                var there = choice.there[key]
                if (there == null) {
                    if (!looked.add(Triple(choice.task, choice.field, key))) continue
                    when (quietly(null) { feature.there(context, repo, choice.task, part) }) {
                        null -> continue
                        AfterCreate.There.NO -> {
                            // From here on it certainly never went: [clear] does the rest, now or in the next run.
                            repo.later.change(mark, choice.task, choice.field) { it.copy(begun = it.begun - key) }
                            continue
                        }
                        AfterCreate.There.YES -> there = true
                        AfterCreate.There.MAYBE -> there = false
                    }
                    repo.later.change(mark, choice.task, choice.field) { it.copy(there = it.there + (key to there)) }
                }
                if (!mark.live) return
                // Kept until somebody is there to hear it.
                if (!Tell.heard && !repo.later.isJustMade(choice.task)) continue
                late += feature.tooLate(context, repo, part, if (there) AfterCreate.There.YES else AfterCreate.There.MAYBE)
                remove(context, repo, feature, choice.task, part, mark)
            }
        }
        if (late.isNotEmpty() && mark.live) Tell.show(context, late.joinToString("\n"))
        clear(context, repo, features, mark)
    }

    // The app stays awake for it without a screen, and is brought back when Android ends it half-way.
    private suspend fun awake(context: Context, repo: TickRepository, work: suspend () -> Unit) {
        val held = repo.offMain { if (Tell.heard) Aftermath.sending(context) else Aftermath.hold(context) }
        try {
            work()
        } finally {
            held.end()
        }
    }

    // Whoever is busy looks once more when it was asked to meanwhile, also in the very last moment of its turn.
    private suspend fun carryOutIfAsked(context: Context, repo: TickRepository, features: List<AfterCreate>, mark: SessionMark) {
        val turn = repo.later.turn(mark)
        while (turn.again && turn.busy.tryLock()) {
            try {
                carryOut(context, repo, features, mark, turn)
            } finally {
                turn.busy.unlock()
            }
        }
    }

    private suspend fun carryOut(context: Context, repo: TickRepository, features: List<AfterCreate>, mark: SessionMark, turn: LaterChoices.Turn) {
        val tried = HashSet<Pair<String, String>>()
        val looked = HashSet<Any>()
        do {
            turn.again = false
            ready(context, repo, features, mark)
            clear(context, repo, features, mark)
            look(context, repo, features, mark, looked)
            for (choice in repo.later.all()) {
                val feature = features.firstOrNull { it.draftField == choice.field } ?: continue
                val key = choice.task to choice.field
                if (choice.ready && key !in tried && one(context, repo, feature, choice, mark)) {
                    tried += key
                    // Taken back while it was under way.
                    if (repo.later.all().any { it.task == choice.task && it.field == choice.field && it.withdrawn.isNotEmpty() }) turn.again = true
                }
                if (!mark.live) return
            }
        } while (turn.again)
        repo.later.askSoon(repo.now())
    }

    private suspend fun ready(context: Context, repo: TickRepository, features: List<AfterCreate>, mark: SessionMark) = repo.later.turn(mark).readying.withLock {
        for (choice in repo.later.all().filter { !it.ready || it.fresh.isNotEmpty() }) {
            val feature = features.firstOrNull { it.draftField == choice.field } ?: continue
            if (choice.value !is JsonArray) {
                val value = quietly(choice.value) { feature.made(context, repo, choice.task, choice.value) }
                repo.later.change(mark, choice.task, choice.field) { if (value == null) null else it.copy(value = value, ready = true) }
                continue
            }
            val todo = JsonArray(if (choice.ready) choice.parts.filter { feature.key(it) in choice.fresh } else choice.parts)
            val keys = todo.map(feature::key).toSet()
            val made = (quietly(todo) { feature.made(context, repo, choice.task, todo) } as? JsonArray).orEmpty().associateBy(feature::key)
            val names = todo.mapNotNull { part -> quietly(null) { feature.nameOf(repo, part) }?.let { feature.key(part) to it } }.toMap()
            // Part by part: others can have been added, sent or taken back meanwhile.
            repo.later.change(mark, choice.task, choice.field) { c ->
                val parts = c.parts.mapNotNull { part -> feature.key(part).let { if (it in keys) made[it] else part } }
                val fresh = if (c.ready) c.fresh - keys else c.parts.map(feature::key).toSet() - keys
                if (parts.isEmpty()) null else c.copy(value = JsonArray(parts), ready = true, fresh = fresh, names = c.names + names)
            }
        }
    }

    /** False: not now. */
    private suspend fun one(context: Context, repo: TickRepository, feature: AfterCreate, choice: LaterChoice, mark: SessionMark): Boolean {
        if (!choice.isDue(repo.now()) || repo.later.creating(choice.task)) return false
        val task = repo.task(choice.task)
        // In the trash: it can come back.
        if (task?.deleted == true) return false
        val seen = Tell.heard || repo.later.isJustMade(choice.task)
        if (choice.refused && !seen) return false
        // Written before it is sent: the app can be ended while it is on its way. What was taken back is not in it.
        var value: JsonElement? = null
        val now = repo.later.change(mark, choice.task, choice.field) { c ->
            val go = c.only({ part -> feature.key(part).let { it !in c.withdrawn && it !in c.fresh } }, feature::key)
            value = go?.value
            if (go == null) c else c.copy(tried = repo.now(), tries = c.tries + 1, begun = if (feature.oneByOne) c.begun else c.begun + go.parts.map(feature::key))
        }
        val send = value
        if (now == null || send == null) return false
        val sentKeys = ((send as? JsonArray) ?: listOf(send)).map(feature::key).toSet()
        val later = Later(choice.task, send, again = choice.tries > 0, seen = seen, known = task != null, last = choice.failed + 1 >= MOST_FAILS, steps = steps(repo, feature, choice, mark))
        repo.later.sending(mark, choice, true)
        val sent = try {
            quietly(AfterCreate.Sent.TROUBLE) { feature.send(context, repo, later) }
        } finally {
            repo.later.sending(mark, choice, false)
        }
        repo.later.change(mark, choice.task, choice.field) { c ->
            when (sent) {
                // What was taken back meanwhile stays until it is known whether the server has it, what was added until it
                // went: at once, because it was not tried yet.
                AfterCreate.Sent.DONE -> c.only({ part -> feature.key(part).let { it in c.withdrawn || it !in sentKeys } }, feature::key)
                    ?.let { left -> if (left.parts.any { feature.key(it) !in left.withdrawn }) left.copy(tried = 0, tries = 0, failed = 0) else left }
                AfterCreate.Sent.OFFLINE -> c
                AfterCreate.Sent.TROUBLE -> c.copy(failed = c.failed + 1)
                // It is there and it works: whatever failed before says nothing any more.
                AfterCreate.Sent.BUSY -> c.copy(failed = 0)
                AfterCreate.Sent.REFUSED -> c.copy(refused = true)
            }
        }
        return true
    }

    private fun steps(repo: TickRepository, feature: AfterCreate, choice: LaterChoice, mark: SessionMark) = object : Later.Steps {
        private suspend fun change(how: (LaterChoice) -> LaterChoice?) = repo.later.change(mark, choice.task, choice.field, how)

        override suspend fun begin(part: JsonElement) = repo.later.begin(mark, choice.task, choice.field, listOf(part), feature::key).isNotEmpty()

        override suspend fun replace(part: JsonElement, by: JsonElement) {
            change { c -> c.copy(value = if (c.value is JsonArray) JsonArray(c.parts.map { if (feature.key(it) == feature.key(part)) by else it }) else by) }
        }

        override suspend fun done(part: JsonElement, arrived: Boolean) {
            val key = feature.key(part)
            change { c -> if (arrived && key in c.withdrawn) c.copy(there = c.there + (key to true)) else c.only({ feature.key(it) != key }, feature::key) }
        }

        override suspend fun refused(parts: List<JsonElement>, why: ServerError, again: Boolean) {
            repo.later.refuse(mark, choice.task, choice.field, parts, why, again, feature::key)
        }
    }

    // A fault in one feature does not stop the others, nor the app.
    private suspend fun <T> quietly(otherwise: T, work: suspend () -> T): T = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("Tick", "Uitvoeren na een nieuwe taak mislukt", e)
        otherwise
    }
}
