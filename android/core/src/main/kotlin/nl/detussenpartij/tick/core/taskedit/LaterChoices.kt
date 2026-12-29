package nl.detussenpartij.tick.core.taskedit

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.account.SessionValue
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.StoreTx

/**
 * One choice that was made for a new task, or files that were added to one that was there already ([AfterCreates.add]):
 * a call of its own ([AfterCreate]), as the phone stores it until the server has it.
 *
 * @property field which feature it is of: the name of its draft field.
 * @property ready the feature did what it can do without the server ([AfterCreate.made]).
 * @property fresh the parts that were added after that, for which it still has to: they do not go before it did.
 * @property tried when it was last sent (ms), and [tries] how often. Not 0: the server may have it already, although the
 *   phone never heard so (the app was ended, the connection was gone).
 * @property failed how often the server gave an error of its own.
 * @property refused the server said no while nobody was there to hear why: only tried again when somebody is.
 * @property begun the parts ([parts], by [AfterCreate.key]) that were on their way to the server at least once: it may
 *   have them. A part that is not in it was certainly never sent.
 * @property withdrawn the parts the person took back: never sent from then on. One that is not in [begun] is gone as
 *   soon as its files are; of any other the server is asked first whether it has it ([AfterCreate.there]).
 * @property there the withdrawn parts the server turned out to have, until the person heard so; false: it may have it.
 * @property names what a part is called ([AfterCreate.nameOf]), for when only the server's id of it is left.
 */
data class LaterChoice(
    val task: String,
    val field: String,
    val value: JsonElement,
    val ready: Boolean = false,
    val tried: Long = 0,
    val tries: Int = 0,
    val failed: Int = 0,
    val refused: Boolean = false,
    val begun: Set<String> = emptySet(),
    val withdrawn: Set<String> = emptySet(),
    val there: Map<String, Boolean> = emptyMap(),
    val fresh: Set<String> = emptySet(),
    val names: Map<String, String> = emptyMap(),
) {
    /** The single things in [value]: each file, each trigger, or the one person. */
    val parts: List<JsonElement> get() = (value as? JsonArray) ?: listOf(value)

    /** The same choice with only the parts that may [stay]; null when that is nothing. */
    internal fun only(stay: (JsonElement) -> Boolean, key: (JsonElement) -> String): LaterChoice? {
        val left = parts.filter(stay)
        if (left.isEmpty()) return null
        val keys = left.mapTo(HashSet(), key)
        return copy(value = if (value is JsonArray) JsonArray(left) else value, begun = begun intersect keys, withdrawn = withdrawn intersect keys, there = there.filterKeys { it in keys }, fresh = fresh intersect keys, names = names.filterKeys { it in keys })
    }

    /** Not before this (ms): every try that did not work makes the wait twice as long. */
    val due: Long get() = if (tries == 0) 0 else tried + pause

    private val pause: Long get() = (FIRST_MS shl (tries - 1).coerceAtMost(20)).coerceAtMost(MOST_MS)

    /** A clock that was set back does not make it wait for ever. */
    fun isDue(now: Long): Boolean = tries == 0 || now !in tried until due

    internal fun toJson(): JsonObject = buildJsonObject {
        put("task", task)
        put("field", field)
        put("value", value)
        if (ready) put("ready", true)
        if (tries > 0) {
            put("tried", tried)
            put("tries", tries)
        }
        if (failed > 0) put("failed", failed)
        if (refused) put("refused", true)
        if (begun.isNotEmpty()) put("begun", JsonArray(begun.map(::JsonPrimitive)))
        if (withdrawn.isNotEmpty()) put("withdrawn", JsonArray(withdrawn.map(::JsonPrimitive)))
        if (there.isNotEmpty()) put("there", JsonObject(there.mapValues { JsonPrimitive(it.value) }))
        if (fresh.isNotEmpty()) put("fresh", JsonArray(fresh.map(::JsonPrimitive)))
        if (names.isNotEmpty()) put("names", JsonObject(names.mapValues { JsonPrimitive(it.value) }))
    }

    companion object {
        const val FIRST_MS = 10_000L
        const val MOST_MS = 6 * 60 * 60_000L

        internal fun of(o: JsonObject): LaterChoice? {
            return LaterChoice(
                task = o.text("task") ?: return null,
                field = o.text("field") ?: return null,
                value = o["value"] ?: return null,
                ready = o.flag("ready") == true,
                tried = o.number("tried")?.toLong() ?: 0,
                tries = o.number("tries")?.toInt() ?: 0,
                failed = o.number("failed")?.toInt() ?: 0,
                refused = o.flag("refused") == true,
                begun = keys(o["begun"]),
                withdrawn = keys(o["withdrawn"]),
                there = (o["there"] as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.content == "true" },
                fresh = keys(o["fresh"]),
                names = (o["names"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.let { k to it.content } }.toMap(),
            )
        }

        private fun keys(o: JsonElement?): Set<String> = (o as? JsonArray).orEmpty().mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.content }
    }
}

/**
 * One part of a choice that cannot be done ([Later.notDone]): it stays with its task as a line that says so and why,
 * until the person takes it away or does it in the task itself. It waits for nothing and is never sent by itself.
 *
 * @property why in the form the server says such a thing, so it is read in the language of the moment.
 * @property again asking again can help: the server kept failing.
 * @property name [LaterChoice.names] of it.
 * @property list the choice was a list of parts.
 * @property gone since when the phone does not have the task any more (ms), or 0: it can come back out of the trash.
 */
data class LaterRefused(
    val task: String,
    val field: String,
    val part: JsonElement,
    val why: ServerError,
    val again: Boolean = false,
    val name: String? = null,
    val list: Boolean = false,
    val gone: Long = 0,
) {
    internal fun toJson(): JsonObject = buildJsonObject {
        put("task", task)
        put("field", field)
        put("part", part)
        put("why", why.body())
        if (again) put("again", true)
        if (name != null) put("name", name)
        if (list) put("list", true)
        if (gone > 0) put("gone", gone)
    }

    internal companion object {
        fun of(o: JsonObject): LaterRefused? {
            return LaterRefused(
                task = o.text("task") ?: return null,
                field = o.text("field") ?: return null,
                part = o["part"] ?: return null,
                why = ServerError.parse(o.text("why").orEmpty()),
                again = o.flag("again") == true,
                name = o.text("name"),
                list = o.flag("list") == true,
                gone = o.number("gone")?.toLong() ?: 0,
            )
        }
    }
}

/**
 * The choices for new tasks that the server does not have yet ([Meta.LATER]). They are written in the step that makes the
 * task and takes its draft away (`TickRepository.addTask`), so the app can be ended at any moment: there is the draft, or
 * the task with everything that was chosen for it. What is added to a task that is there already is written here before
 * anything else is done with it ([add]). Each goes when the server has it, or when the person was told that it cannot be
 * done; of a person or a trigger that then stays with the task ([refused], in a row of its own: [Meta.LATER_REFUSED]).
 *
 * It stands next to the tasks of the account and goes with them: logging out or somebody else's login removes it, and
 * after the server ended a login it waits for the same person. [AfterCreates] does the work.
 */
class LaterChoices internal constructor(private val store: LocalStore, sessions: Sessions, private val soon: (Long) -> Unit = {}) {
    /** Everything that waits, in the order it was chosen. */
    suspend fun all(): List<LaterChoice> = store.read(::read)

    /** The same, again after every change; for a screen. Collect it off the main thread: it reads JSON. */
    val flow: Flow<List<LaterChoice>> = store.meta(Meta.LATER).distinctUntilChanged().map(::parse)

    /** How many things of [field] wait, as [count] counts them; also when nobody is logged in. Those of a task that was deleted do not. */
    suspend fun waiting(field: String, count: (LaterChoice) -> Int = { 1 }): Int = store.read { tx ->
        read(tx).filter { it.field == field && tx.task(it.task)?.deleted != true }.sumOf(count)
    }

    /** What is chosen by hand in the task itself takes the place of what waits for it, and of what could not be done. */
    suspend fun drop(mark: SessionMark, task: String, field: String) {
        change(mark, task, field) { null }
        forget(mark, task, field)
    }

    // ---------- what could not be done ----------

    /** What could not be done, again after every change; for a screen, as [flow]. */
    val refused: Flow<List<LaterRefused>> = store.meta(Meta.LATER_REFUSED).distinctUntilChanged().map(::parseRefused)

    /** [parts] cannot be done: from now on they do not wait, but are lines of their own. Not what was taken back meanwhile. */
    internal suspend fun refuse(mark: SessionMark, task: String, field: String, parts: List<JsonElement>, why: ServerError, again: Boolean, key: (JsonElement) -> String) = store.write(mark) { tx ->
        val all = read(tx)
        val c = all.firstOrNull { it.task == task && it.field == field } ?: return@write
        val keys = parts.mapTo(HashSet(), key) - c.withdrawn
        val no = c.parts.filter { key(it) in keys }
        if (no.isEmpty()) return@write
        write(tx, all.mapNotNull { if (it === c) c.only({ part -> key(part) !in keys }, key) else it })
        val before = refused(tx).filterNot { it.task == task && it.field == field && key(it.part) in keys }
        writeRefused(tx, before + no.map { LaterRefused(task, field, it, why, again, c.names[key(it)], list = c.value is JsonArray) })
    }

    /** Takes the lines of [field] away for those parts that [which] says. */
    suspend fun forget(mark: SessionMark, task: String, field: String, which: (JsonElement) -> Boolean = { true }) {
        store.write(mark) { tx ->
            val all = refused(tx)
            val left = all.filterNot { it.task == task && it.field == field && which(it.part) }
            if (left.size < all.size) writeRefused(tx, left)
        }
    }

    /**
     * What could not be done for [task] and may work now waits again. All of [field] at once, as it went: triggers are set
     * in one go. The server may have it after all, so it counts as tried.
     */
    internal suspend fun retry(mark: SessionMark, task: String, field: String, key: (JsonElement) -> String) = store.write(mark) { tx ->
        val all = read(tx)
        val lines = refused(tx)
        val go = lines.filter { it.task == task && it.field == field && it.again }
        // Something newer waits already.
        if (go.isEmpty() || all.any { it.task == task && it.field == field }) return@write
        val keys = go.map { key(it.part) }
        val names = go.mapNotNull { line -> line.name?.let { key(line.part) to it } }.toMap()
        write(tx, all + LaterChoice(task, field, if (go.first().list) JsonArray(go.map { it.part }) else go.first().part, ready = true, tries = 1, begun = keys.toSet(), names = names))
        writeRefused(tx, lines - go.toSet())
    }

    /** Lines of a task that the phone has not had for [LOST_MS] go. Until then it may be in the trash. */
    internal suspend fun sweep(mark: SessionMark, now: Long) {
        fun next(tx: StoreTx, all: List<LaterRefused>) = all.mapNotNull { line ->
            when {
                tx.task(line.task) != null -> line.copy(gone = 0)
                line.gone == 0L -> line.copy(gone = now)
                else -> line.takeIf { now - it.gone <= LOST_MS }
            }
        }
        if (store.read { tx -> refused(tx).let { it != next(tx, it) } }) store.write(mark) { tx -> writeRefused(tx, next(tx, refused(tx))) }
    }

    private fun refused(tx: StoreTx): List<LaterRefused> = parseRefused(tx.meta(Meta.LATER_REFUSED))

    private fun parseRefused(text: String?): List<LaterRefused> = objects(text).mapNotNull(LaterRefused::of)

    private fun writeRefused(tx: StoreTx, all: List<LaterRefused>) = tx.setMeta(Meta.LATER_REFUSED, if (all.isEmpty()) null else JsonArray(all.map { it.toJson() }).toString())

    /**
     * The person takes [part] of a choice back. From this step on it is not sent any more ([begin] asks in the same
     * way), however soon the app ends. Null: it does not wait any more.
     */
    internal suspend fun withdraw(mark: SessionMark, task: String, field: String, part: String, key: (JsonElement) -> String): LaterChoice? {
        var found = false
        val now = change(mark, task, field) { c ->
            found = c.parts.any { key(it) == part }
            if (found) c.copy(withdrawn = c.withdrawn + part) else c
        }
        return now.takeIf { found }
    }

    /** Those of [parts] that may go to the server, written down as [LaterChoice.begun] in the same step. */
    internal suspend fun begin(mark: SessionMark, task: String, field: String, parts: List<JsonElement>, key: (JsonElement) -> String): List<JsonElement> {
        var go = emptyList<JsonElement>()
        change(mark, task, field) { c ->
            val there = c.parts.map(key)
            go = parts.filter { key(it) in there && key(it) !in c.withdrawn }
            c.copy(begun = c.begun + go.map(key))
        }
        return go
    }

    /** "Send again": what waits for [task] does not have to wait for its next try. */
    internal suspend fun hurry(mark: SessionMark, task: String) {
        for (c in all()) if (c.task == task) change(mark, task, c.field) { it.copy(tried = 0) }
    }

    /**
     * [parts] for a task that is there already, behind what waits for it. Due at once, whatever happened to the others.
     * False: they are not for [mark] any more.
     */
    internal suspend fun add(mark: SessionMark, task: String, field: String, parts: List<JsonElement>, key: (JsonElement) -> String): Boolean = store.write(mark) { tx ->
        val all = read(tx)
        val old = all.firstOrNull { it.task == task && it.field == field }
        if (old == null) write(tx, all + LaterChoice(task, field, JsonArray(parts))) else {
            val there = old.parts.map(key)
            val new = parts.filter { key(it) !in there }
            val now = old.copy(value = JsonArray(old.parts + new), fresh = if (old.ready) old.fresh + new.map(key) else emptySet(), tried = 0, failed = 0, refused = false)
            write(tx, all.map { if (it === old) now else it })
        }
        true
    } == true

    /** In the step that makes [task]. */
    internal fun into(tx: StoreTx, task: String, chosen: Map<String, JsonElement>) {
        if (chosen.isNotEmpty()) write(tx, read(tx) + chosen.map { (field, value) -> LaterChoice(task, field, value) })
    }

    /** [how] the choice changes; null: it is done. Gives what it is now, or null when it is not there (any more) or not for [mark]. */
    internal suspend fun change(mark: SessionMark, task: String, field: String, how: (LaterChoice) -> LaterChoice?): LaterChoice? = store.write(mark) { tx ->
        val all = read(tx)
        val at = all.indexOfFirst { it.task == task && it.field == field }
        if (at < 0) return@write null
        val next = how(all[at])
        if (next != all[at]) write(tx, all.toMutableList().apply { if (next == null) removeAt(at) else set(at, next) })
        next
    }

    /** Is the task still to be made on the server: its creation waits in the outbox, or was set aside? */
    internal suspend fun creating(task: String): Boolean = store.read { tx -> tx.ops().any { it.type == OpType.CREATE && it.taskId == task } }

    /** The server did not want the task itself: the person knows, and decides about it. */
    internal suspend fun setAside(task: String): Boolean = store.read { tx -> tx.ops().any { it.type == OpType.CREATE && it.taskId == task && !it.waiting } }

    /**
     * What waits for its next try gets one with the first round after that. When that is soon the app asks for a round
     * itself, as long as it runs: a server with a short failure, or an app that was ended a moment ago. The first five tries
     * are within three minutes, so also the one that comes after a server let go of a file it never finished (two minutes).
     */
    internal suspend fun askSoon(now: Long) {
        val next = all().filter { it.tries > 0 && !it.refused && it.withdrawn.size < it.parts.size }.minOfOrNull { it.due - now } ?: return
        if (next in 1..SOON_MS) soon(next)
    }

    private fun read(tx: StoreTx): List<LaterChoice> = parse(tx.meta(Meta.LATER))

    private fun parse(text: String?): List<LaterChoice> = objects(text).mapNotNull(LaterChoice::of)

    private fun objects(text: String?): List<JsonObject> = try {
        (text?.let { TickJson.parseToJsonElement(it) } as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    } catch (_: Exception) {
        emptyList()
    }

    private fun write(tx: StoreTx, all: List<LaterChoice>) = tx.setMeta(Meta.LATER, if (all.isEmpty()) null else JsonArray(all.map { it.toJson() }).toString())

    // ---------- in this run of the app ----------

    private val busyWith = SessionValue<Set<Pair<String, String>>>(sessions, emptySet())

    /** What is on its way to the server now: task and field. */
    val sending: StateFlow<Set<Pair<String, String>>> = busyWith.flow

    internal fun sending(mark: SessionMark, choice: LaterChoice, on: Boolean) = busyWith.update(mark) { all -> (choice.task to choice.field).let { if (on) all + it else all - it } }

    // The tasks that were made in this run, with when: whoever made one is there to hear how it went.
    private val made = SessionValue<Map<String, Long>>(sessions, emptyMap())

    internal fun justMade(mark: SessionMark, task: String) = made.update(mark) { all -> all.filterValues { now() - it < THERE_MS } + (task to now()) }

    internal fun isJustMade(task: String): Boolean = made.value[task]?.let { now() - it < THERE_MS } == true

    private fun now() = System.nanoTime() / 1_000_000

    /**
     * One at a time carries things out for a login: two at once would each send the same choice. Whoever comes meanwhile
     * ([again]) leaves it to the one that is busy, who then looks once more.
     */
    internal class Turn(val mark: SessionMark) {
        val busy = Mutex()

        /** Making the choices ready is short, and does not wait for an upload that is under way. */
        val readying = Mutex()
        @Volatile var again = false
    }

    private var turn: Turn? = null

    internal fun turn(mark: SessionMark): Turn = synchronized(this) { turn?.takeIf { it.mark === mark } ?: Turn(mark).also { turn = it } }

    private companion object {
        const val SOON_MS = 3 * 60_000L

        /** As long as a task stays in the trash. */
        const val LOST_MS = 30 * 24 * 60 * 60_000L

        /** So long after Save somebody is thought to be there still, also when no screen of the app is (Quick add). */
        const val THERE_MS = 5 * 60_000L
    }
}
