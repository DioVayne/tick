package nl.detussenpartij.tick

import android.content.Context
import android.util.Log
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.agenda.AgendaData
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncJobs
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.tasklist.ListFollow
import nl.detussenpartij.tick.feature.attachments.Pick
import org.json.JSONObject

/**
 * Where the classes copied from the old app (`src/main/java`: Geo, GeofenceReceiver, SafetyNet, Road, …, and since
 * milestone 4A the widget and Quick add) get their data in the new app. The old app kept the answer of `GET /api/tasks` as text (`Prefs.cache`) and wrote to the server
 * itself (`Api.call`); here the tasks come from the data layer of `:core` (each task still as the server's own JSON,
 * with the changes made on this phone on top) and every write goes through the repository and its outbox.
 *
 * Every function blocks (the database, sometimes the network) and is meant for the background threads those classes
 * already run on: a receiver's `goAsync` thread, a job, the work after a sync. Never call them on the main thread.
 *
 * Such a thread works for one login: it is started with [pin], which takes the [SessionMark] of that moment. What it
 * asks here once that login is over gives nothing and changes nothing, whoever is logged in by then.
 */
class LegacyTasks(
    internal val repo: TickRepository,
    private val engine: SyncEngine,
    private val scope: CoroutineScope,
    /** Asks for the job that sends what waits ([SyncJobs.scheduleFlush]). */
    private val flushLater: () -> Unit = {},
) {
    /**
     * The open tasks as the old cache had them: the JSON array of `GET /api/tasks` as text, in the server's order
     * (pinned first, then by position; subtasks included). A task ticked or deleted on this phone is already gone, a
     * task added or changed here is already as it will be.
     */
    fun cache(): String = cacheOrNull() ?: "[]"

    /**
     * [cache], or null when the tasks could not be read, or are not of the login this thread works for: for a class
     * that would take an empty list for "all gone".
     */
    fun cacheOrNull(): String? = try {
        ours(null) { json(repo.openTasks.first()) }
    } catch (e: Exception) {
        Log.w(TAG, "Open taken lezen mislukt", e)
        null
    }

    /**
     * [cache] after a round of the sync, when that round ends within [timeoutMs]; otherwise what the phone had (the
     * round goes on by itself). As the short `GET /api/tasks` of the old GeofenceReceiver: a task that was done or
     * moved elsewhere a moment ago should not give a notification. Tried also when a round failed a moment ago (the old
     * app always tried), but not when the server said how long to leave it alone.
     */
    fun fresh(timeoutMs: Long): String {
        try {
            mine {
                val round = scope.async(coroutineContext[SessionMark] ?: EmptyCoroutineContext) { engine.sync(Parts.TASKS, atOnce = true) }
                withTimeoutOrNull(timeoutMs) { round.await() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Verse controle mislukt, wat de telefoon had gebruikt", e)
        }
        return cache()
    }

    /**
     * One round of the sync (tasks only), waited for, also when a round failed a moment ago (not when the server said
     * how long to leave it alone). True when the phone now has what the server has.
     */
    fun sync(): Boolean = try {
        mine { engine.sync(Parts.TASKS, atOnce = true) } == SyncResult.Ok
    } catch (e: Exception) {
        false
    }

    /**
     * [sync] after a tap at [tapped] (ms), unless that is done: a round that sent the change also fetched the list (a
     * repeating task on its next time). With battery saver on that was the round of job 102, and one more would find
     * the network closed.
     */
    fun syncAfter(tapped: Long) {
        try {
            val done = mine { repo.syncState.first().run { waiting == 0 && !offline && errorKey == null && (lastSync ?: 0) >= tapped } }
            if (!done) sync()
        } catch (e: Exception) {
            Log.w(TAG, "Verversen na een tik mislukt", e)
        }
    }

    /**
     * Tasks ticked on this phone that the server does not know yet, as the old `Prefs.pending` (id → moment). Always
     * empty here: the data layer takes a ticked task out of the open tasks at once, so the classes that ask this
     * (NotifyDecision, RearmDecision) simply no longer find it.
     */
    fun pending(): JSONObject = JSONObject()

    /**
     * Sets `location_notified` of a task: on the phone at once, and through the outbox on the server (now, or when
     * there is a connection again). False when it could not be stored (no login, the task is gone, the database).
     */
    fun locationNotified(id: String, value: Boolean): Boolean = try {
        mine {
            repo.editTask(id) { put("location_notified", value) }
            handOver()
            repo.task(id)?.json?.flag("location_notified") == value
        }
    } catch (e: Exception) {
        Log.w(TAG, "location_notified bewaren mislukt", e)
        false
    }

    /**
     * A change was stored by a receiver, and the sending goes on by itself; but once the receiver is done, Android may
     * freeze or stop the process. So the flush job is asked for while the change still waits: it finds nothing to do
     * when the change went out after all. The job is of the phone, not of a login: it sends what is there when it runs.
     */
    private suspend fun handOver() {
        if (repo.syncState.first().waiting > 0) flushLater()
    }

    /**
     * "Complete" in a place notification or the widget: ticks the task as the task list does (a repeating task moves
     * on). [occurrence]: the time of a repeating task it was shown for; false when that has passed (`setDone`).
     */
    @JvmOverloads
    fun done(id: String, occurrence: String? = null): Boolean = try {
        mine { repo.setDone(id, occurrence).also { handOver() } }
    } catch (e: Exception) {
        Log.w(TAG, "Afvinken mislukt", e)
        false
    }

    /** Takes that tick back. */
    fun undo(id: String) {
        try {
            mine {
                repo.undoDone(id)
                handOver()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Ongedaan maken mislukt", e)
        }
    }

    /** `POST` [path] with the JSON text [body] as the logged-in account. True when the server took it. Not queued. */
    fun post(path: String, body: String): Boolean = try {
        mine { engine.call("POST", path, TickJson.parseToJsonElement(body)) } is ApiResult.Ok
    } catch (e: Exception) {
        false
    }

    // ---------- the widget, Quick add and the agenda picker (milestone 4A) ----------

    /**
     * What the widget shows, in one read: the open tasks and how the phone and the server stand. Replaces what the old
     * app read from `Prefs` one by one (`cache`, `token`, `userId`, `outbox`, `outboxNote`, `syncError`, `syncOffline`,
     * `lastSync`).
     *
     * @property cache the open tasks, as [LegacyTasks.cache].
     * @property paired somebody is logged in on this phone.
     * @property userId who, or empty.
     * @property waiting how many changes the widget names as waiting: none while the newest was made a moment ago and
     *   nothing failed, all of them once a round failed or the oldest waits longer than `WidgetStatus.QUIET_MS` (the
     *   rule of the old `Outbox.waiting`).
     * @property error the last round failed; [offline] says it was the connection, otherwise [reason] is what the
     *   server said (may be nothing). No connection is no news while nothing waits, the user did not ask for a refresh and
     *   the list is not old (`WidgetStatus.STALE_MS`): with battery saver on every round in the background ends so.
     * @property lastSync when the tasks were last fetched (ms), or 0.
     * @property noteTitle the task of the change the server refused last, or null when there is none; [noteStatus] is
     *   the HTTP status that stopped it and [noteAt] when (ms). The change itself is kept under Settings in the app.
     */
    class Widget(
        @JvmField val cache: String,
        @JvmField val paired: Boolean,
        @JvmField val userId: String,
        @JvmField val waiting: Int,
        @JvmField val error: Boolean,
        @JvmField val offline: Boolean,
        @JvmField val reason: ServerError,
        @JvmField val lastSync: Long,
        @JvmField val noteTitle: String?,
        @JvmField val noteStatus: Int,
        @JvmField val noteAt: Long,
    )

    /** See [Widget]. [now] is the moment the widget is drawn (ms). Blocks; never throws. */
    fun widget(now: Long): Widget = try {
        ours(NO_WIDGET) {
            repo.load()
            val account = repo.account.value as? AccountState.LoggedIn
            val state = repo.syncState.first()
            val fresh = state.lastSync?.let { now - it in 0..WidgetStatus.STALE_MS } == true
            val offline = state.offline && (state.waiting > 0 || state.refreshFailed || !fresh)
            val failed = offline || state.errorKey != null
            val since = state.waitingSince
            val named = state.waiting > 0 && (failed || (since != null && now - since > WidgetStatus.QUIET_MS))
            val note = state.aside.maxByOrNull { it.at }
            Widget(
                cache = json(repo.openTasks.first()),
                paired = account != null,
                userId = account?.userId.orEmpty(),
                waiting = if (named) state.waiting else 0,
                error = failed,
                offline = offline,
                reason = state.error,
                lastSync = state.lastSync ?: 0,
                noteTitle = note?.title,
                noteStatus = note?.status ?: 0,
                noteAt = note?.at ?: 0,
            )
        }
    } catch (e: Exception) {
        Log.w(TAG, "Stand voor de widget lezen mislukt", e)
        NO_WIDGET
    }

    /**
     * The names of all lists: the server's (also empty and shared ones) and those of tasks made on this phone. The old
     * app asked `GET /api/lists` each time; the data layer keeps them and fetches them with a full round.
     */
    fun lists(): List<String> = taskLists().map { it.name }

    /** Has the server said which lists there are ([ListFollow.read])? Then a name that is not in [lists] is of no list any more. */
    fun listsRead(): Boolean = ListFollow.read(taskLists())

    /** The same lists with the fixed id the server gave them (null for a list it has not said yet). */
    internal fun taskLists(): List<TaskList> = try {
        ours(emptyList()) { repo.lists.first() }
    } catch (e: Exception) {
        Log.w(TAG, "Lijsten lezen mislukt", e)
        emptyList()
    }

    /**
     * A new task from Quick add: in the open tasks at once (so in the widget), sent now or when there is a connection
     * again. [list] null or empty is Inbox; [remindAt] is an ISO time or null; [more] is a JSON object with the other
     * fields the server takes on creation (`description`, `repeat` as a rule, `location`). Returns the id of the task,
     * or null when it could not be kept (no title, nobody logged in, the database). [files]: what was picked to attach
     * (a JSON list, `QuickAddActivity.Files`), or null: kept with the task until the server has it.
     */
    @JvmOverloads
    fun add(title: String, list: String?, remindAt: String?, more: String, files: String? = null): String? = try {
        mine {
            val extra = TickJson.parseToJsonElement(more.ifBlank { "{}" }) as? JsonObject ?: JsonObject(emptyMap())
            repo.addTask(title, list?.takeIf { it.isNotBlank() } ?: Task.INBOX, IsoTime.parse(remindAt), more = extra, later = listOfNotNull(files?.let { Pick.FIELD to TickJson.parseToJsonElement(it) }).toMap())
        }
    } catch (e: Exception) {
        Log.w(TAG, "Taak toevoegen mislukt", e)
        null
    }

    /**
     * A new subtask at the bottom of the task [parentId] (in that task's list), as [add] for a task; for the tasks
     * spoken in Quick add (VoiceAdd). Returns the id, or null when it could not be kept (no title, the parent is gone).
     */
    fun addSub(title: String, parentId: String): String? = try {
        mine { repo.addTask(title, parentId = parentId) }
    } catch (e: Exception) {
        Log.w(TAG, "Subtaak toevoegen mislukt", e)
        null
    }

    /**
     * The answer to [upload]: [status] as in [Answer], [body] the answer of a 2xx, and for an error answer what the
     * server said: its i18n key ([key], empty when it gave none) and the variables that go with it.
     */
    class Reply(@JvmField val status: Int, @JvmField val body: String, @JvmField val key: String, private val vars: Map<String, String>) {
        val ok: Boolean get() = status in 200..299

        /** The variable [name] of the error as a number, or [def]. */
        fun number(name: String, def: Int): Int = vars[name]?.toDoubleOrNull()?.toInt() ?: def
    }

    /**
     * Sends [data] (a recording) to `POST` [path] as the logged-in account, as `Api.upload` of the old app. Not
     * queued. Blocks (up to [readMs] for the answer); never throws.
     */
    fun upload(path: String, contentType: String, data: ByteArray, connectMs: Int, readMs: Int): Reply = try {
        when (val r = mine { engine.upload(path, contentType, data, connectMs, readMs) }) {
            null -> Reply(Answer.NO_ACCOUNT, "", "", emptyMap())
            is ApiResult.Ok -> Reply(r.status, r.body, "", emptyMap())
            is ApiResult.Unauthorized -> Reply(401, "", r.error.key.orEmpty(), r.error.vars)
            is ApiResult.Offline -> Reply(Answer.OFFLINE, "", "", emptyMap())
            is ApiResult.Refused -> Reply(r.status, "", r.error.key.orEmpty(), r.error.vars)
            is ApiResult.Failed -> Reply(if (r.status in 100..599) r.status else 500, "", r.error.key.orEmpty(), r.error.vars)
        }
    } catch (e: Exception) {
        Log.w(TAG, "POST $path mislukt", e)
        Reply(Answer.OFFLINE, "", "", emptyMap())
    }

    /** The Tick this phone is on (`https://host`), or empty when none was ever entered. */
    fun base(): String = try {
        mine {
            repo.load()
            when (val a = repo.account.value) {
                is AccountState.LoggedIn -> a.base
                is AccountState.LoggedOut -> a.base
                else -> ""
            }
        }
    } catch (e: Exception) {
        ""
    }

    /**
     * Trades the pairing [code] of a link for a key at the Tick [base], as `Api.redeem` and what followed it in the
     * old PairActivity: the same account keeps the phone's data, another account or another Tick starts clean
     * (`TickRepository.loginWithPairCode`), asked first when that loses something. Blocks; never throws.
     */
    fun pair(base: String, code: String): Paired = paired { repo.loginWithPairCode(base, code) }

    /** The person agreed to losing what [asked] says (`TickRepository.loginAnyway`). Blocks; never throws. */
    fun pairAnyway(asked: LoginResult.WouldLose): Paired = paired { repo.loginAnyway(asked.unsent, asked.others) }

    /** The person went back (`TickRepository.loginCancel`). Blocks; never throws. */
    fun pairCancel() {
        try {
            mine { repo.loginCancel() }
        } catch (e: Exception) {
            Log.w(TAG, "Koppelen afbreken mislukt", e)
        }
    }

    private fun paired(how: suspend () -> LoginResult): Paired = try {
        when (val result = mine { how() }) {
            is LoginResult.Ok -> Paired(true)
            is LoginResult.WouldLose -> Paired(false, result)
            else -> Paired(false)
        }
    } catch (e: Exception) {
        Log.w(TAG, "Koppelen mislukt", e)
        Paired(false)
    }

    /**
     * Asks the server for the appointments of the linked calendars when what the phone has is old, so that they are
     * there when the week grid opens. Nothing on a Tick without linked calendars, or without a connection.
     */
    fun freshAppointments() {
        try {
            mine { AgendaData.freshen(repo, System.currentTimeMillis()) }
        } catch (e: Exception) {
            Log.w(TAG, "Afspraken ophalen mislukt, wat de telefoon had blijft", e)
        }
    }

    /** The data layer itself, for the one screen of Compose in the copied windows ([QuickAgenda]). */
    internal fun repository(): TickRepository = repo

    /** Does the server's settings say [name] (`calendarFeeds`, …)? False until the first answer of the server is in. */
    fun serverFlag(name: String): Boolean = try {
        mine { repo.serverConfig.first().flag(name) }
    } catch (e: Exception) {
        false
    }

    /**
     * The refresh button of the widget: sends what waits (also after a round failed a moment ago) and fetches the
     * tasks and the lists, waited for. True when the phone now has what the server has; how it stands otherwise is in
     * [widget]. [opened]: a job has just got a network for it ([SyncEngine.syncOpened]).
     */
    @JvmOverloads
    fun refresh(opened: Boolean = false): Boolean = try {
        mine { if (opened) engine.syncOpened(REFRESH, byUser = true) else engine.sync(REFRESH, byUser = true) } == SyncResult.Ok
    } catch (e: Exception) {
        false
    }

    /** Fetches only the lists; returns at once. For a round that brought tasks of a list the phone does not know yet. */
    internal fun fetchLists(): Job = scope.launch { engine.sync(Parts(lists = true)) }

    /**
     * The answer of a request that is not a change of a task (`GET /api/places`, `GET /api/geocode`).
     *
     * @property status the HTTP status; [OFFLINE] when there was no answer and [NO_ACCOUNT] when nobody is logged in.
     * @property body the answer as text (empty unless [ok]).
     */
    class Answer(@JvmField val status: Int, @JvmField val body: String) {
        val ok: Boolean get() = status in 200..299

        companion object {
            const val OFFLINE = 0
            const val NO_ACCOUNT = -1
        }
    }

    /** [method] [path] as the logged-in account, with the JSON text [body] or null. Not queued. Blocks; never throws. */
    fun call(method: String, path: String, body: String?): Answer = try {
        when (val r = mine { engine.call(method, path, body?.let(TickJson::parseToJsonElement)) }) {
            null -> Answer(Answer.NO_ACCOUNT, "")
            is ApiResult.Ok -> Answer(r.status, r.body)
            is ApiResult.Unauthorized -> Answer(401, "")
            is ApiResult.Offline -> Answer(Answer.OFFLINE, "")
            is ApiResult.Refused -> Answer(r.status, "")
            is ApiResult.Failed -> Answer(if (r.status in 100..599) r.status else 500, "")
        }
    } catch (e: Exception) {
        Log.w(TAG, "$method $path mislukt", e)
        Answer(Answer.OFFLINE, "")
    }

    /**
     * Follows the open tasks the phone has for as long as the returned job lives: [LegacyLocation] registers a place
     * that was set on this phone without waiting for a sync.
     */
    internal fun follow(block: suspend (Flow<List<Task>>) -> Unit): Job = scope.launch { block(repo.openTasks) }

    // Blocks for [work], for the login this thread is pinned to (nobody else's); not pinned: for who is logged in.
    private fun <T> mine(work: suspend CoroutineScope.() -> T): T = runBlocking(SessionMark.pinned() ?: EmptyCoroutineContext, work)

    // As [mine], for what is read on the phone: [nothing] when the login of this thread is over. Looked at after the
    // reading: as long as that login is there, what the phone holds is of that login.
    private fun <T> ours(nothing: T, read: suspend CoroutineScope.() -> T): T {
        val found = mine(read)
        return if (SessionMark.pinned()?.live != false) found else nothing
    }

    companion object {
        private const val TAG = "Tick"

        private val NO_WIDGET = Widget("[]", paired = true, userId = "", waiting = 0, error = false, offline = false, reason = ServerError.NONE, lastSync = 0, noteTitle = null, noteStatus = 0, noteAt = 0)

        /** The login that work starting now is for: the one this thread works for, or who is logged in ([SessionMark.NOBODY] when nobody is). */
        @JvmStatic
        fun mark(context: Context): SessionMark = SessionMark.pinned() ?: of(context).repo.sessions.current() ?: SessionMark.NOBODY

        /**
         * [pin] for the main thread while the app starts: when who is logged in was not read yet, the thread the work
         * runs on reads it, and not this one.
         */
        internal fun pinSoon(context: Context, work: Runnable): Runnable {
            val mark = SessionMark.pinned() ?: of(context).repo.sessions.peek()
            return if (mark != null) pin(mark, work) else Runnable { pin(context, work).run() }
        }

        /** [mark], or the login of the same person after they had to log in again. */
        @JvmStatic
        fun again(context: Context, mark: SessionMark): SessionMark = of(context).repo.sessions.again(mark)

        /**
         * [work] for a thread, bound to the login of this moment: everything it asks here, sends, or keeps in `Prefs`
         * stops working when that login ends. Every thread of the copied classes starts with this.
         */
        @JvmStatic
        fun pin(context: Context, work: Runnable): Runnable = pin(mark(context), work)

        /** As [pin], for a login that was taken earlier (a popup keeps the one it opened with). */
        @JvmStatic
        fun pin(mark: SessionMark, work: Runnable): Runnable = Runnable { SessionMark.runOn(mark, work) }

        /** What the refresh button fetches: the tasks, and the lists for the pickers of the widget and Quick add. */
        private val REFRESH = Parts(tasks = true, lists = true)

        /** In tests: the adapter every class gets, instead of the one on the app's data layer. */
        @JvmStatic
        @Volatile
        var override: LegacyTasks? = null

        @Volatile private var own: LegacyTasks? = null

        /** The adapter on the app's data layer. */
        @JvmStatic
        fun of(context: Context): LegacyTasks = override ?: own ?: synchronized(this) {
            own ?: TickCore.get(context).let { LegacyTasks(it.repository, it.engine, it.scope) { SyncJobs.scheduleFlush(it.context, soon = true) } }.also { own = it }
        }

        /** [tasks] as the text of a JSON array: every task exactly as the data layer keeps it (the server's JSON). */
        fun json(tasks: List<Task>): String = tasks.joinToString(separator = ",", prefix = "[", postfix = "]") { it.raw }
    }
}
