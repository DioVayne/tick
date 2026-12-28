package nl.detussenpartij.tick.core.taskedit

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.Tell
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
 */
interface AfterCreate {
    /** The name of the draft field this feature reads, with the `@` in front. */
    val draftField: String

    /**
     * The task [taskId] was made on the phone; the server may not have it for a long time. What can be done without the
     * server so that [value] still works then. Gives what is to be kept, or null when there is nothing (more) to do. The
     * app can be ended half-way: then it is asked again with the same value.
     */
    suspend fun made(context: Context, repo: TickRepository, taskId: String, value: JsonElement): JsonElement? = value

    /**
     * The task is on the server: do the call, tell the user when it can not be done, and say how it ended. Not on the main
     * thread (always). [Later.again]: it was sent before and nobody knows how that ended, so look first whether the server
     * has it: nothing may happen twice.
     */
    suspend fun send(context: Context, repo: TickRepository, later: Later): Sent

    /** How [send] ended. */
    enum class Sent {
        /** The server has it, or it cannot be done and the person knows. */
        DONE,

        /** No connection: once more later. */
        OFFLINE,

        /** The server failed (not: said no): once more later, but not for ever ([Later.last]). */
        TROUBLE,

        /** The server said no and nobody is there to hear it: once more when somebody is. */
        REFUSED,
    }
}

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
    private val store: suspend (JsonElement) -> Unit = {},
) {
    /** From now on this is what is still to do: a part of it is done, or about to be. */
    suspend fun keep(value: JsonElement) = store(value)

    /** It cannot be done: [say] why, once. For a task that is gone nobody has to know. */
    fun refused(say: () -> Unit): AfterCreate.Sent = when {
        !known -> AfterCreate.Sent.DONE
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
        // A task the server did not want is told as such.
        if (mark.live && left().isNotEmpty() && !repo.later.setAside(taskId)) onWaits()
    }

    /** A round went well: does what waits and is due, in [scope]. Costs one look at the store when nothing waits. */
    suspend fun afterRound(context: Context, repo: TickRepository, features: () -> List<AfterCreate>, scope: CoroutineScope) = repo.sessions.work { mark ->
        val now = repo.now()
        if (repo.later.all().none { it.isDue(now) }) return@work repo.later.askSoon(now)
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
        do {
            turn.again = false
            ready(context, repo, features, mark)
            for (choice in repo.later.all()) {
                val feature = features.firstOrNull { it.draftField == choice.field } ?: continue
                val key = choice.task to choice.field
                if (choice.ready && key !in tried && one(context, repo, feature, choice, mark)) tried += key
                if (!mark.live) return
            }
        } while (turn.again)
        repo.later.askSoon(repo.now())
    }

    private suspend fun ready(context: Context, repo: TickRepository, features: List<AfterCreate>, mark: SessionMark) = repo.later.turn(mark).readying.withLock {
        for (choice in repo.later.all().filterNot { it.ready }) {
            val feature = features.firstOrNull { it.draftField == choice.field } ?: continue
            val value = quietly(choice.value) { feature.made(context, repo, choice.task, choice.value) }
            repo.later.change(mark, choice.task, choice.field) { if (value == null) null else it.copy(value = value, ready = true) }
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
        // Written before it is sent: the app can be ended while it is on its way.
        repo.later.change(mark, choice.task, choice.field) { it.copy(tried = repo.now(), tries = it.tries + 1) } ?: return false
        val later = Later(choice.task, choice.value, again = choice.tries > 0, seen = seen, known = task != null, last = choice.failed + 1 >= MOST_FAILS) { value ->
            repo.later.change(mark, choice.task, choice.field) { it.copy(value = value) }
        }
        val sent = quietly(AfterCreate.Sent.TROUBLE) { feature.send(context, repo, later) }
        repo.later.change(mark, choice.task, choice.field) {
            when (sent) {
                AfterCreate.Sent.DONE -> null
                AfterCreate.Sent.OFFLINE -> it
                AfterCreate.Sent.TROUBLE -> it.copy(failed = it.failed + 1)
                AfterCreate.Sent.REFUSED -> it.copy(refused = true)
            }
        }
        return true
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
