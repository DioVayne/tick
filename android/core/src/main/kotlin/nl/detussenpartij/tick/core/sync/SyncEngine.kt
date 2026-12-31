package nl.detussenpartij.tick.core.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.Owner
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.data.DayPrefs
import nl.detussenpartij.tick.core.data.FirstUse
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.WebConfig
import nl.detussenpartij.tick.core.places.OpenMap
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.Aside
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.MapTable
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.logic.DefaultTime
import java.net.URLEncoder
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/**
 * Keeps the phone's copy and the server in step. One round ([sync]) first sends the changes that wait in the outbox,
 * in the order they were made, then fetches what was asked for and writes it into the store in one transaction, with
 * the changes that still wait put back on top. A port of `sync`, `drainOutbox`, `load` and `loadOnce` in
 * `public/store.js`, with the waiting times of `Outbox.java`.
 *
 * Rules:
 * - **One round at a time.** Whoever asks during a round gets one round after it, together with everyone else who
 *   asked meanwhile.
 * - **A plain round only reads.** The server is written to only when the outbox holds a change.
 * - **No answer** (offline): everything waits; nothing is counted against a change.
 * - **408, 425, 429** (too slow, too early, too busy; from whoever it comes): nothing is wrong with the change. It
 *   waits, first in line, and nothing is counted against it.
 * - **5xx, and every other answer that is not Tick's own** (no JSON, or a 4xx without a Tick error key: a wifi's
 *   login page, a proxy, a firewall; see [ApiResult.Failed]): the change stays first in line and is tried again later. Only after [SET_ASIDE_ATTEMPTS] tries,
 *   [SET_ASIDE_AFTER_MS] since its first failure, and when the server did answer something else properly since, it is
 *   set aside so the rest can go on.
 * - **Another 4xx of Tick**: the server will never take it: set aside at once (kept, see [SyncState.aside]). Except a 404 on a
 *   change to a task: that task was deleted elsewhere and the change is dropped without a word.
 * - **409 `err.list_changed`**: the list a task was meant for is gone and its name belongs to a shared list now: see
 *   [listTaken]; the rest of the change goes through and the person is told ([ListTaken]).
 * - **401 of Tick**: the key is gone: everything stops and [onUnauthorized] forgets the account.
 * - After a failed round the rounds nobody asked for (app start, timer, network) wait: 30 s, doubling, to at most
 *   5 minutes without a connection and an hour with a failing server. A refresh by the user always goes through.
 * - **While the app is open and a change waits** ([inFront]) nobody has to wait that long: such a round may go ahead
 *   of time, see [early]. It costs one request as long as it does not work (nothing is fetched then), and it leaves
 *   the waiting times above as they are.
 * - **A server that says how long to wait** (`Retry-After`, or a 429 without one) is not asked before that, by nothing
 *   but the user's own refresh; also not by a job or the widget, which do go before the waiting times above.
 *
 * Everything here may be called from any thread; the network and the database are used on [io].
 */
class SyncEngine(
    /** Also for the few calls the repository makes outside a round (a button of a notification, the push address). */
    internal val api: Api,
    /** Who is logged in: every round takes the mark once, at its start, and works for that login only. */
    private val sessions: Sessions,
    private val store: LocalStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /** The port of the PWA's repeat rules, when the app has one (see [RepeatEngine]). */
    @Volatile var repeatEngine: RepeatEngine? = null

    /** Called (inside a round) when the server answers 401 to the key [token][Account.token] of this login. */
    @Volatile var onUnauthorized: suspend (mark: SessionMark, token: String) -> Unit = { _, _ -> }

    /** Called when the server told whose key this is, for a stored login that did not say. */
    @Volatile var onUserKnown: (SessionMark) -> Unit = {}

    /** Called when a round ends while changes still wait for a connection or the server. */
    @Volatile var onWaiting: () -> Unit = {}

    /**
     * Called after every round that ran, with how it ended ([SyncRound]), before [sync] returns to the caller that ran
     * it. Outside the lock: another round may start meanwhile. What is done in it is pinned to the login of the round.
     * `TickCore` hands it to [SyncHooks.afterSync].
     */
    @Volatile var onRound: suspend (SyncRound) -> Unit = {}

    @Volatile private var zone: ZoneId = ZoneId.systemDefault()
    @Volatile private var defaultTime: LocalTime = DefaultTime.FALLBACK
    @Volatile private var me: Me = Me(null)

    /** What a change does to the tasks on the phone. */
    val rules = LocalRules(repeat = { repeatEngine }, zone = { zone }, defaultTime = { defaultTime }, me = { me }, clock = clock)

    private data class Status(val syncing: Boolean = false, val offline: Boolean = false, val errorKey: String? = null, val errorMessage: String? = null, val errorVars: Map<String, String> = emptyMap(), val refreshFailed: Boolean = false)

    private val status = MutableStateFlow(Status())
    private val lock = Any()

    /** The rounds of one login: one at a time. Another login does not wait for the last request of the one before it. */
    private class Line(val mark: SessionMark?) {
        val mutex = Mutex()
        var wanted: Parts? = null
        var wantedByUser = false
        var wantedNow = false
        var wantedAtOnce = false
        var last: SyncResult = SyncResult.Skipped
    }

    private var line = Line(null)

    // Automatic rounds hold back from [failedAt] until [retryAt].
    @Volatile private var failedAt = 0L
    @Volatile private var retryAt = 0L
    @Volatile private var failures = 0

    // The server said not to come back before [askedUntil]; it said so at [askedAt].
    @Volatile private var askedAt = 0L
    @Volatile private var askedUntil = 0L

    /**
     * How the last round that did not work ended: [at] which moment, and since when ([erringSince]) the server gives
     * nothing but errors (null: it does not answer at all). [before]: when the one before it ended, if that did not work
     * either. Null when all is well.
     */
    private class Trouble(val at: Long, val erringSince: Long?, val before: Long?)

    private val trouble = MutableStateFlow<Trouble?>(null)

    /** Another value after every round that did not work, null when all is well: what [SendWhileOpen] follows. */
    internal val troubled: Flow<Any?> get() = trouble

    /**
     * Is a screen of the app on show? Then a change that waits is sent soon after the server is back, and at once when
     * the person does something. In the background the waiting times stay as they are: nobody looks, and job 102 is there.
     */
    @Volatile var inFront: Boolean = false

    /** Is what waits tried by the open app already ([SendWhileOpen])? Then nothing else has to. */
    internal val triedWhileOpen: Boolean get() = inFront && trouble.value != null

    // When the server last answered a request properly (see SET_ASIDE_ATTEMPTS).
    @Volatile private var serverOkAt = 0L

    init {
        sessions.onEnd(::reset)
    }

    /** What went to the server besides the outbox since the round that runs now (or ran last) began: see [told]. */
    private class Told(val taskId: String, val fields: JsonObject, val unless: (Task) -> Boolean)

    // Guarded by [lock].
    private val told = ArrayList<Told>()

    /**
     * The server has just taken [fields] of a task, straight from a screen and not through the outbox (an attachment,
     * a trigger, a length of the AI): they are in the phone's copy at once. An answer of the server that is still on
     * its way was made before that and does not have them. So they are put back on every answer of the round that runs
     * now; the next round is asked for later and is believed again. Call it in the transaction that belongs to the
     * answer.
     *
     * @param unless a task in the server's list that needs them no more: what stands there is newer.
     */
    internal fun told(tx: StoreTx, taskId: String, fields: JsonObject, unless: (Task) -> Boolean = { false }) {
        val new = Told(taskId, fields, unless)
        synchronized(lock) { told += new }
        val task = tx.task(taskId) ?: return
        new.on(task).let { if (it != task) tx.putTask(it) }
    }

    private fun Told.on(task: Task): Task =
        if (task.id != taskId || unless(task) || fields.all { (key, value) -> task.json[key] == value }) task
        else Task.fromJson(JsonObject(task.json + fields)) ?: task

    /** A task of the server, with what it was told meanwhile. */
    private fun retold(task: Task): Task = synchronized(lock) { told.fold(task) { t, new -> new.on(t) } }

    /** The state for the screens; see [SyncState]. */
    val state: Flow<SyncState> = combine(status, store.outbox(), store.meta(Meta.LAST_SYNC)) { s, ops, lastSync ->
        SyncState(
            lastSync = lastSync?.toLongOrNull(),
            syncing = s.syncing,
            offline = s.offline,
            errorKey = s.errorKey,
            errorMessage = s.errorMessage,
            errorVars = s.errorVars,
            waiting = ops.count { it.waiting },
            aside = ops.filter { !it.waiting }.map { op ->
                val a = op.aside!!
                AsideChange(op.seq, op.type, op.taskId, op.title, a.status, a.key, a.message, a.at, a.vars)
            },
            waitingSince = ops.filter { it.waiting }.minOfOrNull { it.at },
            refreshFailed = s.refreshFailed,
        )
    }.distinctUntilChanged()

    /** The time zone the server counts in (its `TIMEZONE` setting); the phone's own until the server said. */
    val timeZone: ZoneId get() = zone

    /** True when the last round failed: a connection that comes back is worth a round. */
    val wantsNetwork: Boolean get() = status.value.offline || retryAt > 0

    /**
     * One round: send what waits, then fetch [parts]. Returns when the round that covers this request has ended.
     *
     * @param byUser the user asked (pull to refresh, login): do not hold back after an earlier failure, and fetch the
     *   server's settings even when they were fetched a moment ago.
     * @param soon the person did something in the app (a change, another screen): a reason to try again what waits,
     *   see [early].
     * @param atOnce do not hold back after an earlier failure either, but do leave a server alone that said how long to
     *   wait: for a job that has a network now, and for the widget.
     */
    suspend fun sync(parts: Parts = Parts.ALL, byUser: Boolean = false, soon: Boolean = false, atOnce: Boolean = false): SyncResult {
        // Always who is there now, whatever the caller is pinned to: a round is nobody's work in particular.
        val mark = withContext(io) { sessions.current() }
        val line = synchronized(lock) {
            if (line.mark !== mark) line = Line(mark)
            line.also {
                it.wanted = (it.wanted ?: Parts.NONE) + parts
                it.wantedByUser = it.wantedByUser || byUser
                it.wantedNow = it.wantedNow || soon
                it.wantedAtOnce = it.wantedAtOnce || atOnce
            }
        }
        var ran: SyncRound? = null
        val result = line.mutex.withLock {
            val todo: Parts
            val user: Boolean
            val now: Boolean
            val go: Boolean
            synchronized(lock) {
                // Null: a round that started after this request took it along.
                todo = line.wanted ?: return@withLock line.last
                user = line.wantedByUser
                now = line.wantedNow
                go = line.wantedAtOnce
                line.wanted = null
                line.wantedByUser = false
                line.wantedNow = false
                line.wantedAtOnce = false
            }
            val startedAt = clock()
            val sent = ArrayList<OutboxOp>()
            val result = try {
                if (mark == null) SyncResult.NoAccount else withContext(io + mark) { round(mark, todo, user, now, go, sent) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                broken(mark, e)
            } finally {
                mark?.ifLive { status.update { it.copy(syncing = false) } }
            }
            line.last = result
            ran = SyncRound(result, todo, startedAt, sent)
            result
        }
        // What follows a round (place alerts, …) runs for the caller whose request started it, not for those it took along.
        ran?.let { round ->
            try {
                withContext(mark ?: SessionMark.NOBODY) { onRound(round) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // what hangs on the sync never changes how the sync ended
            }
        }
        return result
    }

    /**
     * As [sync], for a job that Android has just given a network (with battery saver on it is closed otherwise). No
     * connection, right after another round that had none: once more after [pause]. Android remembers for two seconds
     * that it could not find the server's name, and gives this round the same answer without looking.
     */
    suspend fun syncOpened(parts: Parts, byUser: Boolean = false, atOnce: Boolean = false, pause: suspend () -> Unit = { delay(NAME_MS) }): SyncResult {
        val result = sync(parts, byUser = byUser, atOnce = atOnce)
        val justBefore = trouble.value?.let { t -> t.before != null && t.at - t.before in 0 until NAME_MS } == true
        if (result != SyncResult.Offline || !justBefore) return result
        pause()
        return sync(parts, byUser = byUser, atOnce = atOnce)
    }

    /** A round for the changes that wait, when there are any; asks the server nothing when there are none. */
    suspend fun sendWaiting() {
        if (waits()) sync(Parts.NONE)
    }

    /** Is there a change that still has to be sent? */
    suspend fun waits(): Boolean = store.read { tx -> tx.ops().any { it.waiting } }

    /**
     * Tries again what could not be sent, when it is time ([early]). [soon]: the person is busy in the app (another
     * screen, back in the app; `wake` in public/app.js). Asks nothing when no round failed, or while one runs: then
     * what waits is on its way already.
     */
    suspend fun retry(soon: Boolean = false) {
        if (trouble.value == null || synchronized(lock) { line.mutex.isLocked }) return
        if (waits()) sync(Parts.NONE, soon = soon)
    }

    /**
     * A request to the server as the logged-in account, for what is not a change of a task (a feature that reports
     * the state of this phone). Not queued and not retried: the caller decides what a failure means. Null when nobody
     * is logged in.
     */
    suspend fun call(method: String, path: String, body: JsonElement? = null): ApiResult? = withContext(io) {
        sessions.mark()?.let { api.call(it, method, path, body) }
    }

    /**
     * Sends [data] (a recording) to the server as the logged-in account, see [Api.upload]. Not queued and not retried.
     * Null when nobody is logged in.
     */
    suspend fun upload(path: String, contentType: String, data: ByteArray, connectTimeoutMs: Int, readTimeoutMs: Int): ApiResult? = withContext(io) {
        sessions.mark()?.let { api.upload(it, path, contentType, data, connectTimeoutMs, readTimeoutMs) }
    }

    /** The network is back: a round that was waiting after "offline" may go at once. */
    fun networkBack() {
        if (status.value.offline) {
            failures = 0
            retryAt = 0
        }
    }

    // A login ends: everything in memory that belonged to it goes, in the same step.
    private fun reset() {
        failures = 0
        retryAt = 0
        askedUntil = 0
        trouble.value = null
        synchronized(lock) { told.clear() }
        serverOkAt = 0
        zone = ZoneId.systemDefault()
        defaultTime = DefaultTime.FALLBACK
        me = Me(null)
        status.value = Status()
    }

    /** Reads the stored time zone and user into memory; before the first round, so local changes count in the right zone. */
    suspend fun loadSettings() {
        val mark = sessions.mark() ?: return
        val (zoneId, web) = store.read { it.meta(Meta.ZONE) to it.meta(Meta.WEB_CONFIG) }
        mark.ifLive { settings(mark.userId, zoneId, web) }
    }

    private fun settings(userId: String?, zoneId: String?, web: String?) {
        zone = WebConfig.zone(zoneId) ?: ZoneId.systemDefault()
        defaultTime = DayPrefs.of(web).defaultTime
        me = Me(userId?.ifEmpty { null }, web?.let(WebConfig::parse)?.text("userName"))
    }

    /**
     * A change made on this phone: [build] makes it from the tasks as they are now (or null: nothing to do), it is
     * applied to the phone's tasks and put in the outbox, all in one transaction. Returns once it is safely stored;
     * sending is the next round's work.
     */
    suspend fun change(mark: SessionMark, build: (StoreTx) -> OutboxOp?): OutboxOp? = store.write(mark) { tx -> add(tx, build(tx)) }

    /** As [change], and what belongs to it in the same step: with the first change goes all that [also] does, or nothing of it. */
    suspend fun change(mark: SessionMark, build: (StoreTx) -> OutboxOp?, also: (StoreTx, OutboxOp, add: (OutboxOp?) -> Unit) -> Unit): OutboxOp? =
        store.write(mark) { tx -> add(tx, build(tx))?.also { first -> also(tx, first) { add(tx, it) } } }

    private fun add(tx: StoreTx, change: OutboxOp?): OutboxOp? {
        val op = prepare(tx, change ?: return null)
        applyLocal(tx, op)
        return tx.addOp(op)
    }

    /**
     * What a change says besides what the person did, from what the phone knows at that moment, for a server it may
     * reach only days later:
     * - the fixed id of the list it is about ([ServerPoints]; `listIdOf` in store.js): by then the list can have
     *   another name, and its name can belong to another list. A new list gets an id of its own;
     * - what an undo of a repeating task goes back to ([RepeatStep]): the server knows that itself, but this phone puts
     *   the undo back on top of every list it gets until the server has it;
     * - where a rhythm without a reminder starts (`withStart` in store.js): today, not the day it arrives. Not on
     *   somebody else's task: the server takes its owner's default time and zone, which are not known here.
     */
    private fun prepare(tx: StoreTx, op: OutboxOp): OutboxOp {
        val more = LinkedHashMap<String, JsonElement>()
        val field = ServerPoints.idField(op.type)
        if (field != null && field !in op.bodyJson && op.parentId == null) {
            val ref = if (op.type == OpType.LIST_CREATE) ServerPoints.listId(newId())
            else ServerPoints.listOf(op)?.let { name -> tx.lists().firstOrNull { it.name == name }?.ref }
            if (ref != null) more[field] = JsonPrimitive(ref)
        }
        var task = op.task
        if (ServerPoints.startless(op.bodyJson) && op.parentId == null) {
            val t = if (op.type == OpType.CREATE) op.task?.let(Task::fromRaw) else tx.task(op.taskId)
            val owner = t?.json?.text("user_id")
            if (t != null && t.remindAt == null && t.parentId == null && (owner == null || owner == me.id)) {
                val start = JsonPrimitive(rules.defaultStart())
                more["remind_at"] = start
                if (op.type == OpType.CREATE) task = t.edit { put("remind_at", start) }.raw
            }
        }
        if (op.type == OpType.UPDATE && op.bodyJson.flag("done") == false) tx.task(op.taskId)?.let { rules.stepBack(it, op, Steps.read(tx)) }?.let { task = it.toJson().toString() }
        return if (more.isEmpty() && task == op.task) op else op.copy(body = JsonObject(op.bodyJson + more).toString(), task = task)
    }

    // A change on the phone: the tasks (LocalRules) and, for a change to a list, the lists (ListRules).
    private fun applyLocal(tx: StoreTx, op: OutboxOp) {
        Steps.with(tx, clock()) { rules.apply(tx, op, it) }
        if (op.type.isList) tx.lists().let { was -> ListRules.apply(was, op).let { if (it != was) tx.replaceLists(it) } }
    }

    /**
     * Puts a change that was set aside back in line (as a new change at the end: its old number may have been passed
     * by newer changes to the same task). With a new task come the changes to that task that were set aside after it.
     */
    suspend fun retryAside(seq: Long): Boolean = sessions.mark()?.let { retryAside(it, seq) } == true

    private suspend fun retryAside(mark: SessionMark, seq: Long): Boolean? = store.write(mark) { tx ->
        val group = asideGroup(tx, seq)
        for (old in group) {
            tx.removeOp(old.seq)
            val fresh = old.copy(seq = 0, attempts = 0, firstFailAt = null, aside = null)
            applyLocal(tx, fresh)
            tx.addOp(fresh)
        }
        group.isNotEmpty()
    }

    /** Drops a change that was set aside for good (with a new task: also the changes to that task). */
    suspend fun dropAside(seq: Long): Boolean = sessions.mark()?.let { dropAside(it, seq) } == true

    private suspend fun dropAside(mark: SessionMark, seq: Long): Boolean? = store.write(mark) { tx ->
        val group = asideGroup(tx, seq)
        group.forEach { tx.removeOp(it.seq) }
        group.isNotEmpty()
    }

    private fun asideGroup(tx: StoreTx, seq: Long): List<OutboxOp> {
        val ops = tx.ops().filter { !it.waiting }
        val op = ops.firstOrNull { it.seq == seq } ?: return emptyList()
        if (op.type != OpType.CREATE) return listOf(op)
        return ops.filter { it.seq == seq || it.taskId == op.taskId || it.parentId == op.taskId }
    }

    // ---------- one round ----------

    private suspend fun round(mark: SessionMark, parts: Parts, byUser: Boolean, soon: Boolean, atOnce: Boolean, sent: MutableList<OutboxOp>): SyncResult {
        val account = mark.account ?: return SyncResult.NoAccount
        // Not simply "before retryAt": a clock that was ahead and is set back would hold up the rounds for that long.
        val ahead = !byUser && (!atOnce && clock() in failedAt until retryAt || clock() in askedAt until askedUntil)
        if (ahead) {
            val waits = waits()
            if (!waits || !early(soon)) {
                // Held back, but not forgotten: a change that waits is sent by the flush job, also when nothing else happens.
                if (waits) mark.ifLive(onWaiting)
                return SyncResult.Skipped
            }
        }
        // The server was away while the app was open: once it is back the lists on the screen are from before that.
        val back = !byUser && inFront && trouble.value != null
        mark.ifLive {
            status.update { it.copy(syncing = true) }
            synchronized(lock) { told.clear() }
        }
        claim(mark, account)

        val flush = flush(mark)
        flush.answers.mapTo(sent) { it.first }
        if (!mark.live) return SyncResult.NoAccount // the login ended meanwhile: this round is nobody's any more
        when (flush.stopped) {
            is ApiResult.Unauthorized -> return unauthorized(mark, account)
            ApiResult.Offline -> return failed(mark, ApiResult.Offline, byUser, ahead)
            else -> Unit
        }
        // Tried ahead of time and it still does not work: one request was enough to know. What there is to fetch waits
        // for the round that would have come anyway.
        if (ahead && flush.stopped != null && flush.answers.isEmpty()) return failed(mark, flush.stopped, byUser, ahead = true)
        // Only light changes, and all of them arrived: the server's answers are enough, no new list of tasks needed.
        // Not when the server put a task in a list with another name: that list was renamed, and its other tasks with it.
        val light = !back && !parts.tasks && flush.stopped == null && !flush.trouble && flush.answers.all { (op, res) -> lightOp(op) && !renamed(op, res) }
        // Something went wrong with a change (or it touches more than its own task): fetch all it may have touched.
        val want = if (back && flush.stopped == null) Parts.ALL else if (light || parts.tasks) parts else parts + Parts.CHANGED
        val result = fetch(mark, account, want, byUser, if (light) flush.answers else emptyList())
        if (result != SyncResult.Ok) return result
        // A change the server keeps failing on still waits: say so, and do not hammer.
        flush.stopped?.let { return failed(mark, it, byUser) }
        val ended = !mark.ifLive {
            failures = 0
            retryAt = 0
            askedUntil = 0
            trouble.value = null
            status.update { it.copy(offline = false, errorKey = null, errorMessage = null, errorVars = emptyMap(), refreshFailed = false) }
        }
        return if (ended) SyncResult.NoAccount else SyncResult.Ok
    }

    /** The database belongs to one account: empty it when it holds another's, and say whose it is now. */
    private suspend fun claim(mark: SessionMark, account: Account) {
        val (zoneId, web) = store.write(mark) { tx ->
            val was = tx.meta(Meta.OWNER)
            if (was != null && Owner.whose(was, account) == Owner.Whose.OTHER) {
                // Should not happen (login and logout empty the store); never show one account the other's tasks.
                tx.allTasks().forEach { tx.removeTask(it.id) }
                tx.ops().forEach { tx.removeOp(it.seq) }
                tx.replaceLists(emptyList())
                for (key in listOf(Meta.DEVICE, Meta.LAST_SYNC, Meta.FIRST_SYNC, Meta.CONFIG, Meta.CONFIG_AT, Meta.OPEN_MAP, Meta.WEB_CONFIG, Meta.ZONE, Meta.RESYNC, Meta.LIST_TAKEN, Meta.FIRST_USE, Meta.STEPS, Meta.LATER, Meta.LATER_REFUSED)) tx.setMeta(key, null)
            }
            // A login that does not know yet whose it is does not take away what the database does know.
            val owner = if (was != null && Owner.whose(was, account) == Owner.Whose.UNKNOWN && account.userId.isEmpty()) Owner.normal(was) else owner(account)
            if (was != owner) tx.setMeta(Meta.OWNER, owner)
            tx.meta(Meta.ZONE) to tx.meta(Meta.WEB_CONFIG)
        } ?: return
        mark.ifLive { settings(account.userId, zoneId, web) }
    }

    private class Flush(val answers: List<Pair<OutboxOp, JsonObject?>>, val trouble: Boolean, val stopped: ApiResult?)

    /** Sends the outbox in order (`drainOutbox` in store.js). [Flush.stopped]: why it stopped before the end, or null. */
    private suspend fun flush(mark: SessionMark): Flush {
        val answers = ArrayList<Pair<OutboxOp, JsonObject?>>()
        var trouble = false
        var device: String? = null
        var points: ServerPoints? = null
        while (true) {
            val ops = store.read { it.ops() }
            // After reading: a change read after the login ended is somebody else's (and sending looks again).
            if (!mark.live) return Flush(answers, true, null)
            val op = ops.firstOrNull { it.waiting } ?: break
            val id = device ?: deviceId(mark)?.also { device = it } ?: return Flush(answers, true, null)
            if (points == null && ServerPoints.named(op)) points = when (val known = points(mark)) {
                is Points.Known -> known.points
                is Points.Unknown -> return Flush(answers, true, known.why)
            }
            // Tick answers every change with a JSON object; anything else that says "yes" did not come from Tick.
            val res = send(mark, id, op, (points ?: ServerPoints.NONE).body(op)).let { if (it is ApiResult.Ok && it.obj == null) ApiResult.Failed(it.status, ServerError.NONE) else it }
            when {
                res is ApiResult.Ok -> {
                    mark.ifLive { serverOkAt = clock() }
                    answers += op to res.obj
                    store.write(mark) { tx ->
                        tx.removeOp(op.seq)
                        // The id the list really has, for the changes after this one, also when the fetch does not come.
                        val made = if (op.type == OpType.LIST_CREATE) res.obj?.text(ServerPoints.ID) else null
                        if (made != null) tx.lists().let { was -> ListRules.made(was, op, made).let { if (it != was) tx.replaceLists(it) } }
                    }
                }
                res is ApiResult.Offline || res is ApiResult.Unauthorized -> return Flush(answers, true, res)
                (res is ApiResult.Failed && res.status in NOT_NOW) || (res is ApiResult.Refused && res.status in NOT_NOW) -> return Flush(answers, true, res)
                res is ApiResult.Refused && res.error.key == ServerPoints.LIST_CHANGED && op.type.isTaskInList && ServerPoints.listOf(op) != null -> {
                    trouble = true
                    store.write(mark) { listTaken(it, op) }
                }
                res is ApiResult.Failed -> {
                    trouble = true
                    val now = clock()
                    val firstFailAt = op.firstFailAt ?: now
                    val failed = op.copy(attempts = op.attempts + 1, firstFailAt = firstFailAt)
                    val serverWorks = serverOkAt > firstFailAt
                    if (failed.attempts < SET_ASIDE_ATTEMPTS || now - firstFailAt < SET_ASIDE_AFTER_MS || !serverWorks) {
                        store.write(mark) { it.updateOp(failed) }
                        return Flush(answers, true, res) // again later
                    }
                    store.write(mark) { it.updateOp(failed.copy(aside = aside(res, now))) }
                }
                else -> {
                    trouble = true
                    // 404 on a change to a task: deleted elsewhere, the change lapses quietly. Unless its own creation was
                    // set aside: then it stays with it, so trying the creation again brings both back.
                    val orphan = ops.any { !it.waiting && it.type == OpType.CREATE && it.taskId == op.taskId }
                    val gone = res is ApiResult.Refused && res.status == 404 && op.type != OpType.CREATE && !orphan
                    val set = op.copy(aside = aside(res, clock()))
                    store.write(mark) { tx ->
                        if (gone) tx.removeOp(op.seq) else tx.updateOp(set)
                        Unit
                    }
                }
            }
        }
        return Flush(answers, trouble, null)
    }

    private sealed interface Points {
        class Known(val points: ServerPoints) : Points

        /** Nobody answered, or not Tick: the change waits, and nothing counts against it. */
        class Unknown(val why: ApiResult) : Points
    }

    /**
     * What the server takes. Normally stored; after a login that the server ended the outbox is there without the rest
     * ([LocalStore.wipeButUnsent]), and a change must not go out by its name alone then: the server is asked first.
     */
    private suspend fun points(mark: SessionMark): Points {
        store.read { it.meta(Meta.CONFIG) }?.let { return Points.Known(ServerPoints.of(it)) }
        return when (val res = withContext(io) { api.call(mark, "GET", "/api/config") }) {
            is ApiResult.Ok -> {
                val config = res.obj?.toString() ?: return Points.Unknown(ApiResult.Failed(res.status, ServerError.NONE))
                // Not CONFIG_AT: this round still fetches the settings as it would have.
                store.write(mark) { it.setMeta(Meta.CONFIG, config) }
                Points.Known(ServerPoints.of(config))
            }
            is ApiResult.Refused -> if (res.status in NOT_NOW) Points.Unknown(res) else Points.Known(ServerPoints.NONE)
            else -> Points.Unknown(res)
        }
    }

    /**
     * The list a task was meant for is gone, and its name now belongs to a list shared with others ([ServerPoints.LIST_CHANGED]):
     * the server did nothing. A new task goes to Inbox (`sendOrInbox` in store.js), with everything else that was
     * filled in. A task that was moved stays in the list it was in: the only thing asked for cannot be done, and Inbox
     * is not what the person chose either; whatever else was in the same change does go through. The person is told ([ListTaken]).
     */
    private fun listTaken(tx: StoreTx, op: OutboxOp) {
        val made = op.type == OpType.CREATE
        val list = ServerPoints.listOf(op).orEmpty()
        if (made) {
            val inbox = JsonPrimitive(Task.INBOX)
            fun inbox(raw: String?): String? = raw?.let(Task::fromRaw)?.edit { put("list", inbox) }?.raw ?: raw
            tx.updateOp(op.copy(body = JsonObject(op.bodyJson - ServerPoints.LIST_ID + ("list" to inbox)).toString(), task = inbox(op.task)))
            for (kid in tx.ops()) if (kid.parentId == op.taskId) tx.updateOp(kid.copy(task = inbox(kid.task)))
            // Only while it stands where it was made: a later change may have moved it already, and that one still waits.
            for (t in listOfNotNull(tx.task(op.taskId)) + tx.kids(op.taskId)) if (t.list == list) tx.putTask(t.edit { put("list", inbox) })
        } else {
            // The place among the tasks of that list goes with it.
            val left = JsonObject(op.bodyJson - ServerPoints.LIST_ID - "list" - "position")
            if (left.keys.all { it == "at" }) tx.removeOp(op.seq) else tx.updateOp(op.copy(body = left.toString()))
        }
        tx.setMeta(Meta.LIST_TAKEN, ListTaken.format(ListTaken.parse(tx.meta(Meta.LIST_TAKEN)) + ListTaken(op.title, list, made)))
    }

    private fun aside(res: ApiResult, at: Long): Aside = when (res) {
        is ApiResult.Refused -> Aside(res.status, res.error.key, res.error.message, at, res.error.vars)
        is ApiResult.Failed -> Aside(res.status, res.error.key, res.error.message, at, res.error.vars)
        else -> Aside(0, null, null, at)
    }

    /** The request for a change (`toHttp` and `sendOp` in store.js). */
    private suspend fun send(mark: SessionMark, device: String, op: OutboxOp, fields: JsonObject): ApiResult = withContext(io) {
        val path = "/api/tasks/" + URLEncoder.encode(op.taskId, "UTF-8")
        when (op.type) {
            OpType.CREATE -> api.call(mark, "POST", "/api/tasks", fields)
            OpType.DELETE -> api.call(mark, "DELETE", path)
            OpType.RESTORE -> api.call(mark, "POST", "$path/restore", JsonObject(emptyMap()))
            OpType.REVIEWED -> api.call(mark, "POST", "$path/reviewed", JsonObject(emptyMap()))
            OpType.LIST_CREATE -> api.call(mark, "POST", "/api/lists", fields)
            OpType.LIST_RENAME -> api.call(mark, "POST", "/api/lists/rename", fields)
            OpType.LIST_DELETE -> api.call(mark, "POST", "/api/lists/delete", fields)
            OpType.UPDATE -> {
                // `at`: when the change was made here; arriving later (offline), the server skips the fields that
                // changed elsewhere after that moment. A tick carries its own `at`. `sent`: this phone's clock now, so
                // the server can correct `at` when that clock is off. x-tick-op lets it recognise an outdated request.
                val body = fields + mapOf(
                    "at" to (fields["at"] ?: JsonPrimitive(IsoTime.format(op.at))),
                    "sent" to JsonPrimitive(IsoTime.format(clock())),
                )
                api.call(mark, "PATCH", path, JsonObject(body), headers = mapOf("x-tick-op" to "$device:${op.seq}"))
            }
        }
    }

    /**
     * The id of this database for `x-tick-op`: the outbox numbers count up per database. It lives in the database, so
     * an emptied one (another account, logged out) gets a new id and its numbers may start again.
     */
    private suspend fun deviceId(mark: SessionMark): String? = store.write(mark) { tx ->
        tx.meta(Meta.DEVICE) ?: newId().also { tx.setMeta(Meta.DEVICE, it) }
    }

    /** Fetches [want] and writes it, with [answers] (the server's answers to light changes), in one transaction. */
    private suspend fun fetch(mark: SessionMark, account: Account, want: Parts, byUser: Boolean, answers: List<Pair<OutboxOp, JsonObject?>>): SyncResult {
        val now = clock()
        val (configAt, unset, openMap) = store.read { Triple(it.meta(Meta.CONFIG_AT)?.toLongOrNull(), it.meta(Meta.CONFIG) == null || it.meta(Meta.WEB_CONFIG) == null, it.meta(Meta.OPEN_MAP)) }
        val configAge = now - (configAt ?: 0L)
        // A light round leaves the settings alone, but not when the phone has none: after the switch-over the app may
        // not be opened for days, and what works in the background (the phone's calendars, Quick add) reads them.
        val configDue = (want.config && (byUser || configAge !in 0 until CONFIG_EVERY_MS)) || (want.tasks && unset)
        // Whether there is a map without a login: with the settings, but only until the Tick has one, and never for a
        // light round (a map is for somebody who looks). When it goes again, the map itself finds out.
        val helloDue = want.config && !OpenMap.kept(openMap) && (configDue || openMap == null)
        fun get(path: String) = api.call(mark, "GET", path)
        // All at once: every request is a trip over the network.
        val results = coroutineScope {
            listOf(
                if (want.tasks) async(io) { get("/api/tasks") } else null,
                if (want.done) async(io) { get("/api/tasks?done=1&limit=$DONE_LIMIT") } else null,
                if (want.lists) async(io) { get("/api/lists") } else null,
                if (configDue) async(io) { get("/api/config") } else null,
                if (configDue) async(io) { get("/config.js") } else null,
                if (helloDue) async(io) { get(OpenMap.ASK) } else null,
            ).map { it?.await() }
        }
        val (openRes, doneRes, listsRes, configRes, webRes) = results
        if (results.any { it is ApiResult.Unauthorized }) return unauthorized(mark, account)

        val open = (openRes as? ApiResult.Ok)?.array?.let(::tasks)
        // The tasks decide whether the round worked; a failure of the rest leaves what was there.
        if (openRes != null && open == null) return failed(mark, openRes, byUser)
        if (openRes != null) mark.ifLive { serverOkAt = clock() }
        val done = (doneRes as? ApiResult.Ok)?.array?.let(::tasks)
        val lists = (listsRes as? ApiResult.Ok)?.array?.mapNotNull { (it as? JsonObject)?.let(TaskList::fromJson) }
        val config = (configRes as? ApiResult.Ok)?.obj
        val web = (webRes as? ApiResult.Ok)?.let { WebConfig.parse(it.body) }
        val maps = OpenMap.said(results.last())
        val userId = account.userId.ifEmpty { web?.text("userId").orEmpty() }

        val written = store.write(mark) { tx ->
            if (open != null || done != null) merge(tx, open, done, now)
            applyAnswers(tx, answers)
            if (open != null) FirstUse.synced(tx, done = done != null)
            if (lists != null) {
                // A change to a list that still waits (the server kept failing on it) stays on top, as with the tasks.
                val kept = tx.ops().filter { it.waiting && it.type.isList }.fold(lists) { all, op -> ListRules.apply(all, op) }
                if (kept != tx.lists()) tx.replaceLists(kept)
            }
            if (config != null) tx.put(Meta.CONFIG, config.toString())
            if (maps != null) tx.put(Meta.OPEN_MAP, OpenMap.keep(maps))
            if (web != null) {
                tx.put(Meta.WEB_CONFIG, web.toString())
                // A zone this phone does not know: the phone's own is used then, and not the one of an earlier answer.
                tx.put(Meta.ZONE, WebConfig.zone(web)?.id)
            }
            if (config != null) tx.setMeta(Meta.CONFIG_AT, now.toString())
            if (userId != account.userId) tx.setMeta(Meta.OWNER, owner(account.copy(userId = userId)))
            if (open != null) clock().toString().let { at ->
                if (tx.meta(Meta.FIRST_SYNC) == null) tx.setMeta(Meta.FIRST_SYNC, at)
                tx.setMeta(Meta.LAST_SYNC, at)
            }
            true
        }
        if (written == null) return SyncResult.NoAccount
        // A key from before user ids (a login taken over from the current app): now the server said whose it is.
        val newest = mark.account
        if (userId != account.userId && newest != null && newest.userId.isEmpty() && sessions.renew(mark, newest.copy(userId = userId))) onUserKnown(mark)
        if (web != null) mark.ifLive { settings(userId, WebConfig.zone(web)?.id, web.toString()) }
        // Without the tasks (a light round) the other answers say whether there is a connection.
        if (openRes == null && results.any { it == ApiResult.Offline }) return failed(mark, ApiResult.Offline, byUser)
        return SyncResult.Ok
    }

    private fun tasks(array: JsonArray): List<Task> = array.mapNotNull { (it as? JsonObject)?.let(Task::fromJson) }

    private fun StoreTx.put(key: String, value: String?) {
        if (meta(key) != value) setMeta(key, value)
    }

    /**
     * The server's tasks become the phone's tasks, with the waiting changes applied on top again (`loadOnce` in
     * store.js: "state = snapshot, then queued.forEach(applyLocal)"). Only rows that differ are written.
     *
     * [open] null: the open tasks were not fetched (keep them); [done] null: the done ones were not fetched: keep the
     * ones the phone has, unless the server now shows them open.
     */
    private fun merge(tx: StoreTx, open: List<Task>?, done: List<Task>?, now: Long) {
        val current = tx.allTasks().associateBy { it.id }
        val next = LinkedHashMap<String, Task>()
        (open ?: current.values.filter { !it.done && !it.deleted }).forEach { next[it.id] = retold(it) }
        (done ?: current.values.filter { it.done && !it.deleted }).forEach { next.putIfAbsent(it.id, retold(it)) }
        // Deleted on this phone: the server's lists no longer have them. Kept a day, so restoring works at once.
        for (t in current.values) {
            val at = t.deletedAt?.toEpochMilli() ?: continue
            if (now - at < KEEP_DELETED_MS) next.putIfAbsent(t.id, t)
        }
        val waiting = tx.ops().filter { it.waiting }
        // A restore that still waits: the server has the task in its trash, so start from the phone's copy.
        for (op in waiting) if (op.type == OpType.RESTORE && op.taskId !in next) {
            current[op.taskId]?.let { t -> (listOf(t) + current.values.filter { it.parentId == t.id }).forEach { next.putIfAbsent(it.id, it) } }
        }
        // A task taken back here whose undo still waits is done on the server, and so may be in neither answer: the done
        // ones were not fetched, or it is older than the newest [DONE_LIMIT]. Start from the phone's copy, with all that
        // was opened together with it. (Deleted elsewhere: the server says so when the undo gets there.)
        for (op in waiting) if (op.type == OpType.UPDATE && op.bodyJson.flag("done") == false && op.taskId !in next) {
            current[op.taskId]?.let { t -> current.values.filter { it.id == t.id || it.parentId == t.id || it.id == t.parentId }.forEach { next.putIfAbsent(it.id, it) } }
        }
        val table = MapTable(next)
        Steps.with(tx, clock()) { steps -> waiting.forEach { rules.apply(table, it, steps) } }
        for ((id, t) in next) if (current[id] != t) tx.putTask(t)
        for (id in current.keys) if (id !in next) tx.removeTask(id)
    }

    /**
     * Puts the server's answer to a sent change into the phone's task (`applyAnswer` in store.js): what the server
     * filled in itself (position, times, rhythm) is right at once, without fetching the whole list. Not for a task
     * that has a newer change waiting: that change's own answer brings the task.
     */
    private fun applyAnswers(tx: StoreTx, answers: List<Pair<OutboxOp, JsonObject?>>) {
        if (answers.isEmpty()) return
        val busy = tx.ops().filter { it.waiting }.map { it.taskId }.toSet()
        for ((op, res) in answers) {
            val id = res?.text("id") ?: continue
            if (op.type != OpType.CREATE && op.type != OpType.UPDATE) continue
            if (id in busy) continue
            val t = tx.task(id)
            if (t != null) {
                Task.fromJson(JsonObject(t.json + res))?.let(::retold)?.let { if (it != t) tx.putTask(it) }
            } else if (op.type == OpType.CREATE && res.flag("done") != true && (res["deleted_at"] ?: JsonNull) is JsonNull) {
                Task.fromJson(res)?.let(tx::putTask)
            }
        }
    }

    // [account] as the round began: a key that was replaced meanwhile is not the one the server refused.
    private suspend fun unauthorized(mark: SessionMark, account: Account): SyncResult {
        if (mark.live) onUnauthorized(mark, account.token)
        return SyncResult.Unauthorized
    }

    /** A round that did not work: remember why and hold back the rounds nobody asked for. One [ahead] of time does not make those wait longer. */
    private suspend fun failed(mark: SessionMark, res: ApiResult, byUser: Boolean, ahead: Boolean = false): SyncResult {
        val offline = res == ApiResult.Offline
        val error = when (res) {
            is ApiResult.Failed -> res.error
            is ApiResult.Refused -> res.error
            else -> ServerError.NONE
        }
        val key = if (offline) null else error.key ?: SyncState.LOAD_FAILED
        val here = mark.ifLive {
            val asked = (res as? ApiResult.Failed)?.retryAfterMs ?: (res as? ApiResult.Refused)?.retryAfterMs
            val busy = asked != null || (res as? ApiResult.Failed)?.status == TOO_MANY || (res as? ApiResult.Refused)?.status == TOO_MANY
            if (!ahead || busy) holdBack(if (offline) MAX_OFFLINE_BACKOFF_MS else MAX_SERVER_BACKOFF_MS)
            val now = clock()
            if (busy) {
                askedAt = now
                askedUntil = if (asked != null) now + asked.coerceAtMost(MAX_SERVER_BACKOFF_MS) else retryAt
            }
            trouble.value = Trouble(now, if (offline) null else trouble.value?.erringSince ?: now, trouble.value?.at)
            status.update { it.copy(offline = offline, errorKey = key, errorMessage = if (offline) null else error.message, errorVars = error.vars, refreshFailed = offline && (byUser || it.refreshFailed)) }
        }
        if (!here) return SyncResult.NoAccount
        if (waits()) mark.ifLive(onWaiting)
        return if (offline) SyncResult.Offline else SyncResult.Failed(key ?: SyncState.LOAD_FAILED)
    }

    /** One more failure in a row: automatic rounds wait [BACKOFF_MS], doubling, up to [max]. Only while the login is there ([SessionMark.ifLive]). */
    private fun holdBack(max: Long) {
        failures++
        failedAt = clock()
        retryAt = failedAt + (BACKOFF_MS shl (failures - 1).coerceIn(0, 16)).coerceAtMost(max)
    }

    /**
     * May a round go now although it should still hold back? Only for a change that waits while the app is open
     * ([inFront]), and not before the server wants it. The person did something ([soon]): when the last try is
     * [SOON_MS] ago (`wake` in public/app.js has the same 3 s). By itself: after [OPEN_MS], so what waits is there
     * within half a minute after the server is back. A server that has given nothing but errors for
     * [ERRING_MS] is not down for a moment (a restart, a new version): then these become [OPEN_MS] and [ERRING_EVERY_MS].
     */
    private fun early(soon: Boolean): Boolean = inFront && againIn(soon) == 0L

    /** So long (ms) until [early] says yes. */
    internal fun againIn(soon: Boolean = false): Long {
        val t = trouble.value ?: return 0
        val now = clock()
        val long = t.erringSince?.let { now - it >= ERRING_MS } == true
        val pause = if (soon) (if (long) OPEN_MS else SOON_MS) else if (long) ERRING_EVERY_MS else OPEN_MS
        // A clock that was set back does not count as "a moment ago".
        val after = if (now in t.at until t.at + pause) t.at + pause - now else 0
        val asked = if (now in askedAt until askedUntil) askedUntil - now else 0
        return maxOf(after, asked)
    }

    /**
     * The phone's own storage failed in the middle of a round (full, damaged): say so and hold back like after any
     * failed round, instead of taking the app down. Only the kind of error is kept, never what was being stored.
     */
    private fun broken(mark: SessionMark?, e: Exception): SyncResult {
        mark?.ifLive {
            holdBack(MAX_SERVER_BACKOFF_MS)
            // The server may have had the change already: not sent again every few seconds.
            askedAt = failedAt
            askedUntil = retryAt
            trouble.value = Trouble(failedAt, trouble.value?.erringSince ?: failedAt, trouble.value?.at)
            status.update { it.copy(errorKey = SyncState.LOAD_FAILED, errorMessage = e.javaClass.simpleName, errorVars = emptyMap()) }
        }
        return SyncResult.Failed(SyncState.LOAD_FAILED)
    }

    companion object {
        /** "Not now": the change is fine and nothing counts against it (`drainOutbox` in store.js has the same three). */
        private val NOT_NOW = setOf(408, 425, 429)

        private const val TOO_MANY = 429

        /** A change that got this many errors from the server … */
        const val SET_ASIDE_ATTEMPTS = 5

        /** … and whose first error is this old, leaves the queue, so the rest does not keep waiting. */
        const val SET_ASIDE_AFTER_MS = 10 * 60_000L

        /** After a failed round: wait this long, twice as long after every next failure. */
        const val BACKOFF_MS = 30_000L
        const val MAX_OFFLINE_BACKOFF_MS = 5 * 60_000L
        const val MAX_SERVER_BACKOFF_MS = 60 * 60_000L

        /** Longer than Android keeps "unknown name" (`TTL_NANOS` in its `AddressCache`: 2 s), see [syncOpened]. */
        const val NAME_MS = 2_500L

        /** The app is open and a change waits: tried again so long after a round that did not work … */
        const val OPEN_MS = 20_000L

        /** … and so long after it when the person does something. */
        const val SOON_MS = 3_000L

        /** A server that gives errors for this long: only every [ERRING_EVERY_MS] from then on. */
        const val ERRING_MS = 5 * 60_000L
        const val ERRING_EVERY_MS = 5 * 60_000L

        /** How many done tasks the phone keeps (the newest). */
        const val DONE_LIMIT = 100

        /** The server's settings are fetched at most this often, unless the user asks. */
        const val CONFIG_EVERY_MS = 60 * 60_000L

        /** So long a task deleted on this phone stays (hidden) on it, for restoring. */
        const val KEEP_DELETED_MS = 24 * 60 * 60_000L

        /** Fields whose change touches nothing but the task itself (no subtasks, order, lists or ticking). */
        private val LIGHT_FIELDS = setOf(
            "title", "description", "pinned", "claimed", "watch", "location_notified", "remind_at", "location", "duration_min", "duration_source",
        )

        /** Whether the server's answer to this change is enough (no new list of tasks needed). `lightOp` in store.js. */
        fun lightOp(op: OutboxOp): Boolean = when (op.type) {
            // Looked at (Tidy up): nothing but the task's own mark changes, and the phone has set that already.
            OpType.CREATE, OpType.REVIEWED -> true
            OpType.UPDATE -> op.bodyJson.keys.all { it in LIGHT_FIELDS }
            else -> false
        }

        /** Did the server put the task of [op] in a list with another name than the change said ([ServerPoints.listIds])? */
        private fun renamed(op: OutboxOp, res: JsonObject?): Boolean {
            if (ServerPoints.LIST_ID !in op.bodyJson) return false
            return res?.text("list")?.let { it != op.bodyJson.text("list") } == true
        }

        /** What a round after this change has to fetch (`partsFor` in store.js). */
        fun partsFor(op: OutboxOp, knownLists: Collection<String>): Parts {
            if (!lightOp(op)) return Parts.CHANGED
            // A new task in a list the server did not give yet: the lists, for that list's fixed id.
            val newList = op.type == OpType.CREATE && op.parentId == null && op.bodyJson.text("list")?.let { it !in knownLists } == true
            return Parts(lists = newList)
        }

        fun owner(account: Account): String = Owner.of(account)
    }
}
