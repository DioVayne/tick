package nl.detussenpartij.tick.core.ai

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.account.SessionLock
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.account.SessionValue
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.calendar.OnlineCall
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.logic.AiBudget
import nl.detussenpartij.tick.logic.TaskDuration
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/** One step the AI thought of, as it stands in the question: its text can be changed, and it can be left out. */
data class SplitStep(val text: String, val on: Boolean = true)

/**
 * The steps the AI thought of for one task, with what the person changed in them. None of it is in the task yet.
 *
 * @property title the title of the task they were made for.
 * @property left how much of the day's budget is left, when that is little ([AiBudget.leftPercent]).
 * @property nr which answer this is: another one gets another number.
 */
data class Split(val title: String, val steps: List<SplitStep>, val left: Int? = null, val nr: Long = 0) {
    /** The steps to add: those that are ticked and say something. */
    val chosen: List<String> get() = steps.filter { it.on }.mapNotNull { step -> step.text.trim().takeIf { it.isNotEmpty() } }
}

/**
 * Clearer titles the AI thought of for one task, and what the person typed or picked.
 *
 * @property title the title of the task they were made for.
 */
data class TitleIdeas(val title: String, val ideas: List<String>, val own: String = "")

/**
 * How far the server is with sorting the old tasks into small, big and unclear.
 *
 * @property rest the budget of the day is used up: no more help from the AI until tomorrow.
 */
data class Sorting(val unclear: Set<String> = emptySet(), val rest: Boolean = false, val total: Int = 0, val done: Int = 0, val left: Int = 0)

/** What was used of the day's budget, in tokens (`GET /api/ai/usage`). */
data class AiUsage(val used: Double, val budget: Double, val resetAt: Instant)

/**
 * The help of the AI, for the features `makesmaller`, `aimanager` and the block "AI features" of Settings: the calls of
 * public/makesmaller.js, public/aimanager.js and public/aifeatures.js. All of it needs the server right now, and
 * [split], [titles] and [sortPortion] use up some of the budget of the day: they are only called for what the person
 * does, at the moments the web app calls them.
 *
 * An answer is kept here under the task it is about, so it cannot land with another one, and for as long as this login
 * is there: a screen that was turned or closed meanwhile finds it, and nothing has to be asked twice. The suggestions
 * change nothing about a task; adding them goes through the ordinary functions of the repository.
 * Get it with `TickRepository.ai`.
 *
 * @param told puts what the server just took in a task on the phone, unless the task says it is not needed: `SyncEngine.told`.
 * @param settled sends the changes of this task that still wait on the phone: the server reads the task itself.
 */
class AiHelp internal constructor(
    private val store: LocalStore,
    private val sessions: Sessions,
    private val online: OnlineCall,
    private val told: (tx: StoreTx, taskId: String, fields: JsonObject, unless: (Task) -> Boolean) -> Unit,
    private val settled: suspend (SessionMark, taskId: String) -> Online?,
) {
    private val splitsNow = SessionValue<Map<String, Split>>(sessions, emptyMap())
    private val titlesNow = SessionValue<Map<String, TitleIdeas>>(sessions, emptyMap())
    private val sortingNow = SessionValue<Sorting?>(sessions, null)
    private val usageNow = SessionValue<AiUsage?>(sessions, null)
    private val turn = SessionLock()
    private val numbers = AtomicLong()

    /** The steps that were thought of and not used or thrown away yet, by the id of their task. */
    val splits: StateFlow<Map<String, Split>> = splitsNow.flow

    /** The same for clearer titles. */
    val ideas: StateFlow<Map<String, TitleIdeas>> = titlesNow.flow

    /** Null until the server said. */
    val sorting: StateFlow<Sorting?> = sortingNow.flow

    /** The last answer of [loadUsage]. */
    val usage: StateFlow<AiUsage?> = usageNow.flow

    /** Lets the AI split a task into small steps (`POST /api/makesmaller/tasks/:id`): they come in [splits]. */
    suspend fun split(taskId: String): Online = about(taskId, "/api/makesmaller/tasks/" + path(taskId)) { title, res ->
        val steps = texts(res.obj, "steps").map(::SplitStep)
        val left = AiBudget.leftPercent(res.obj?.number("left"), res.obj?.number("budget"))
        splitsNow.update(this) { it + (taskId to Split(title, steps, left, numbers.incrementAndGet())) }
        steps.size
    }

    /** What the person changed in the steps; null: they were used or thrown away. */
    fun keepSplit(taskId: String, split: Split?) {
        splitsNow.update(sessions.peek() ?: return) { if (split == null) it - taskId else it + (taskId to split) }
    }

    /** Lets the AI think of clearer titles (`POST /api/aimanager/tasks/:id/titles`): they come in [ideas]. */
    suspend fun titles(taskId: String): Online = about(taskId, "/api/aimanager/tasks/" + path(taskId) + "/titles") { title, res ->
        val found = texts(res.obj, "titles").take(MAX_TITLES)
        // What was typed while the AI was thinking stays.
        titlesNow.update(this) { it + (taskId to TitleIdeas(title, found, it[taskId]?.own.orEmpty())) }
        found.size
    }

    /** What the person typed or picked; null: it was used or not needed. */
    fun keepIdeas(taskId: String, ideas: TitleIdeas?) {
        titlesNow.update(sessions.peek() ?: return) { if (ideas == null) it - taskId else it + (taskId to ideas) }
    }

    private suspend fun about(taskId: String, path: String, done: suspend SessionMark.(title: String, ApiResult.Ok) -> Int): Online = online.work { mark ->
        settled(mark, taskId)?.let { return@work it }
        val title = store.read { it.task(taskId) }?.title.orEmpty()
        val res = online.patient("POST", path) { done(title, it) }
        if (res is Online.Refused && res.key in USED_UP) sortingNow.update(mark) { (it ?: Sorting()).copy(rest = true) }
        res
    }

    // ---------- sorting the old tasks ----------

    /**
     * `load` in public/aimanager.js: asks how far the server is with the old tasks, and lets it sort one portion after
     * another until all have their place, the budget is used up, there is no connection, or it gets no further. Call it
     * for as long as Tidy up is open: cancelling stops after the portion that is under way.
     */
    suspend fun sort() {
        if (look() !is Online.Ok) return
        while (true) {
            currentCoroutineContext().ensureActive()
            val now = sorting.value ?: return
            if (now.rest || now.left <= 0) return
            if (sortPortion() !is Online.Ok || sorting.value?.left == now.left) return
        }
    }

    /** `GET /api/aimanager`: how far it is, without the AI. */
    suspend fun look(): Online = sorted("GET", "/api/aimanager")

    /** `POST /api/aimanager/sort`: one portion. */
    suspend fun sortPortion(): Online = sorted("POST", "/api/aimanager/sort")

    // One at a time, and an answer that is paid for is always taken.
    private suspend fun sorted(method: String, path: String): Online = withContext(NonCancellable) {
        online.work { mark -> turn.withLock(mark) { online.patient(method, path) { adopt(it.obj) } } }
    }

    /** `apply`: what is unclear, whether the AI rests, how far it is, and the new lengths in the tasks. */
    private suspend fun SessionMark.adopt(answer: JsonObject?): Int {
        val o = answer ?: return 0
        val progress = o.child("progress")
        fun count(key: String) = progress?.number(key)?.toInt()?.takeIf { it >= 0 }
        val total = count("total")
        val done = count("done")
        val left = count("left")
        val lengths = o.child("durations").orEmpty().mapNotNull { (id, d) -> (d as? JsonObject)?.number("min")?.let { id to it.toInt() } }
        if (lengths.isNotEmpty()) {
            store.write(this) { tx ->
                for ((id, minutes) in lengths) {
                    // Only where there is nothing yet: a length chosen by hand, or a newer one, wins.
                    told(tx, id, JsonObject(mapOf(TaskDuration.MINUTES to JsonPrimitive(minutes), TaskDuration.SOURCE to JsonPrimitive(TaskDuration.BY_AI)))) {
                        it.durationSource != null || it.deleted
                    }
                }
            }
        }
        sortingNow.update(this) { before ->
            val known = before ?: Sorting()
            val now = known.copy(unclear = texts(o, "unclear").toSet(), rest = o.flag("rest") == true)
            if (total == null || done == null || left == null) now else now.copy(total = total, done = done, left = left)
        }
        return lengths.size
    }

    /**
     * It is clear now what has to be done for this task (`DELETE /api/aimanager/unclear/:id`). Here at once; when the
     * server does not hear of it, it sorts the task anew later.
     */
    suspend fun clear(taskId: String): Online = online.work { mark ->
        sortingNow.update(mark) { it?.copy(unclear = it.unclear - taskId) }
        online("DELETE", "/api/aimanager/unclear/" + path(taskId), null) { 1 }
    }

    // ---------- the budget ----------

    /** `GET /api/ai/usage`: what was used today; it comes in [usage]. */
    suspend fun loadUsage(): Online {
        val res = online("GET", "/api/ai/usage", null) { answer ->
            val o = answer.obj
            val used = o?.number("used")
            val budget = o?.number("budget")
            val reset = IsoTime.parse(o?.text("reset_at"))
            if (used == null || budget == null || reset == null) 0 else {
                usageNow.set(this, AiUsage(used, budget, reset))
                1
            }
        }
        return if (res == Online.Ok(0)) Online.Refused(null, null) else res
    }

    companion object {
        /** The server says with these that the budget of the day is used up: the person's, or that of the AI service. */
        val USED_UP = setOf("err.ai_limit", "err.ai_quota")

        /** So many suggestions a card shows at most. */
        const val MAX_TITLES = 3

        private fun path(id: String) = URLEncoder.encode(id, "UTF-8").replace("+", "%20")

        /** The texts at [key] that say something. */
        private fun texts(o: JsonObject?, key: String): List<String> =
            (o?.get(key) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf(String::isNotBlank) }
    }
}
