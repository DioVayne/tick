package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.AccountStore
import nl.detussenpartij.tick.core.account.AddressCheck
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.account.TickAddress
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.Auth
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.WebConfig
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.notify.PushAddress
import nl.detussenpartij.tick.core.notify.PushConfig
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncState
import java.text.Collator
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The one door between the screens and the data: tasks, lists, the login and the state of the sync. Screens (and the
 * widget, and features) use only this; they never touch the database, the Api or the outbox.
 *
 * Reading is done with the flows: each gives what the phone has at once (also offline) and a new value only when it
 * really changed. Their work (opening the database, reading, comparing) runs on a background thread; collect them
 * anywhere.
 *
 * Changing is done with the `suspend` functions. Each shows its result at once (the flows give the new state before
 * the server knows), puts the change in the outbox and returns; sending happens behind the scenes, now or when there
 * is a connection again. Call them from any coroutine; they never block the main thread.
 *
 * Get it with `TickCore.get(context).repository`.
 */
class TickRepository(
    private val accounts: AccountStore,
    private val store: LocalStore,
    private val engine: SyncEngine,
    private val login: Login,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** Called with true after a login (or when a stored login was found) and false after the account was forgotten. */
    private val onAccount: (loggedIn: Boolean) -> Unit = {},
    /** Called after the data of an account was removed from the phone: logout, a revoked key, another login. */
    private val onWiped: () -> Unit = {},
) {
    private val accountState = MutableStateFlow<AccountState>(AccountState.Loading)
    private val loading = Mutex()
    @Volatile private var loaded = false

    // Ticks of repeating tasks made in this run of the app: task id -> the id of that tick, so undo turns back exactly
    // that step (`justDone` in store.js).
    private val ticks = ConcurrentHashMap<String, String>()

    init {
        engine.onUnauthorized = { account -> forget(account) }
        engine.onUserKnown = { known ->
            accountState.update { if (it is AccountState.LoggedIn && it.base == known.base) AccountState.LoggedIn(known.base, known.userId) else it }
        }
    }

    // ---------- reading ----------

    /** Who is logged in. [AccountState.Loading] for the first moments after the app starts. */
    val account: StateFlow<AccountState> = accountState

    /** The open tasks (subtasks included, the trash not), in the order of the list: pinned first, then by position. */
    val openTasks: Flow<List<Task>> = store.openTasks()

    /** The tasks done most recently (at most [SyncEngine.DONE_LIMIT] from the server), newest first. */
    val recentlyDone: Flow<List<Task>> = store.doneTasks()

    /** The lists with their number of open tasks, Inbox first, then by name. */
    val lists: Flow<List<TaskList>> =
        combine(store.lists(), store.openTasks(), store.doneTasks()) { server, open, done -> mergeLists(server, open, done) }.distinctUntilChanged()

    /** Last sync, offline, errors, changes that wait or were set aside. */
    val syncState: Flow<SyncState> = engine.state

    /** What the server allows (layer 2 of the feature switches); [ServerConfig.NONE] until the first answer. */
    val serverConfig: Flow<ServerConfig> =
        combine(store.meta(Meta.CONFIG), store.meta(Meta.WEB_CONFIG)) { config, web -> serverConfig(config, web) }.distinctUntilChanged()

    /** The time zone Tick counts in: the server's setting, or the phone's own zone until the server said. */
    val timeZone: Flow<ZoneId> = store.meta(Meta.ZONE).map { WebConfig.zone(it) ?: ZoneId.systemDefault() }.distinctUntilChanged()

    /** The name of who is logged in, as the server gave it with its settings; null until then. */
    val userName: Flow<String?> = store.meta(Meta.WEB_CONFIG).map { userName(it) }.distinctUntilChanged()

    /** The settings of the server a date needs: the first day of the week and the time of a date without a time. */
    val dayPrefs: Flow<DayPrefs> = store.meta(Meta.WEB_CONFIG).map { DayPrefs.of(it) }.distinctUntilChanged()

    /** The task with this id as the phone has it now (open, done or in the trash), or null. */
    suspend fun task(id: String): Task? = store.read { it.task(id) }

    // ---------- the account ----------

    /** Reads the stored login. Done by `TickCore.start`; every other function here does it first when needed. */
    suspend fun load() {
        if (loaded) return
        loading.withLock {
            if (loaded) return
            withContext(io) {
                val stored = accounts.load()
                accountState.value = stored?.let { AccountState.LoggedIn(it.base, it.userId) } ?: AccountState.LoggedOut(accounts.base())
                try {
                    engine.loadSettings()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The database does not open: the app still starts, and the first sync says what is wrong.
                }
                loaded = true
                if (stored != null) onAccount(true)
            }
        }
    }

    /** Step 1 of logging in (not in a build with a fixed address): is [input] a Tick? The address is remembered. */
    suspend fun checkAddress(input: String): AddressCheck = withContext(io) {
        load()
        login.checkAddress(input).also {
            if (it is AddressCheck.Ok && accounts.load() == null) {
                accounts.setBase(it.base)
                accountState.value = AccountState.LoggedOut(it.base)
            }
        }
    }

    /**
     * Logs in with email address and password on the Tick at [base] (from [checkAddress], or the build's own address).
     * On [LoginResult.Ok] the account is stored, [account] says logged in, and the first sync has started.
     */
    suspend fun loginWithPassword(base: String, email: String, password: String): LoginResult = withContext(io) {
        load()
        val origin = TickAddress.normalize(base) ?: return@withContext LoginResult.Failed(0, ServerError.NONE)
        val oldKey = accounts.load()?.takeIf { it.base == origin }?.token
        login.withPassword(origin, email, password, oldKey).also { accept(it) }
    }

    /** Logs in with an API key made in the web app (the fallback when the password way is not possible). */
    suspend fun loginWithKey(base: String, key: String): LoginResult = withContext(io) {
        load()
        val origin = TickAddress.normalize(base) ?: return@withContext LoginResult.Failed(0, ServerError.NONE)
        login.withKey(origin, key).also { accept(it) }
    }

    private suspend fun accept(result: LoginResult) {
        val account = (result as? LoginResult.Ok)?.account ?: return
        // In this order: first nothing of the old account may be written any more, then its data goes.
        engine.reset()
        ticks.clear()
        store.wipe()
        onWiped()
        accounts.save(account)
        store.write { it.setMeta(Meta.OWNER, SyncEngine.owner(account)) }
        accountState.value = AccountState.LoggedIn(account.base, account.userId)
        onAccount(true)
        scope.launch { engine.sync(Parts.ALL, byUser = true) }
    }

    /**
     * Logs out on this phone: the key, the tasks, the outbox and the stored settings of the server go; the address and
     * what belongs to the phone (the user's feature switches) stay. Changes that were not sent yet are lost. The key
     * itself stays valid on the server until it is removed there (Settings → Devices in the web app): an API key
     * cannot revoke itself.
     */
    suspend fun logout() = withContext(io) {
        load()
        val account = accounts.load()
        // While the key still works: take this phone's push address off the server (no answer: FCM tells the server later).
        if (account != null) dropPush(account, Api.CONNECT_TIMEOUT_MS / 2)
        forget(account)
    }

    /** Forgets [account]; when another login took its place meanwhile, nothing happens. */
    private suspend fun forget(account: Account?) {
        val current = accounts.load()
        if (account != null && current != null && current.token != account.token) return
        engine.reset()
        ticks.clear()
        accounts.clearLogin()
        store.wipe()
        onWiped()
        accountState.value = AccountState.LoggedOut(accounts.base())
        onAccount(false)
    }

    // ---------- sync ----------

    /** The user asked for fresh data: sends what waits and fetches everything. Returns when that round has ended. */
    suspend fun refresh(): SyncResult {
        load()
        return engine.sync(Parts.ALL, byUser = true)
    }

    /** Tries a change that was set aside ([SyncState.aside]) again. */
    suspend fun retryAside(seq: Long) {
        if (engine.retryAside(seq)) send(Parts.CHANGED)
    }

    /** Drops a change that was set aside. */
    suspend fun dropAside(seq: Long) {
        engine.dropAside(seq)
    }

    // ---------- changing tasks ----------

    /**
     * A new task, at the top of [list]; with [parentId] a new subtask at the bottom of that task (in its list).
     * [more] adds other fields the server takes on creation (`description`, `location`, `repeat`, …).
     * Returns the id of the new task (it is in [openTasks] at once), or null when the title is empty or nobody is logged in.
     */
    suspend fun addTask(
        title: String,
        list: String = Task.INBOX,
        remindAt: Instant? = null,
        parentId: String? = null,
        more: JsonObject = JsonObject(emptyMap()),
    ): String? {
        val name = title.trim()
        if (name.isEmpty()) return null
        val extra = more.filterValues { it !is JsonNull && !(it is JsonPrimitive && it.isString && it.content.isEmpty()) }
        return change { tx ->
            val id = newId()
            val parent = parentId?.let(tx::task)
            if (parentId != null && parent == null) return@change null
            val open = tx.allTasks().filter { !it.done && !it.deleted }
            // On top (the server settles the final position when it gets the task); a subtask goes below its siblings.
            val position = if (parent == null) open.minOfOrNull { it.position }?.minus(STEP) ?: 0.0
            else open.filter { it.parentId == parent.id }.maxOfOrNull { it.position }?.plus(STEP) ?: 0.0
            val inList = parent?.list ?: list.trim().ifEmpty { Task.INBOX }
            val remind = remindAt?.let { JsonPrimitive(IsoTime.format(it)) }
            val task = buildJsonObject {
                put("id", id)
                put("description", "")
                put("remind_at", JsonNull)
                put("notified", false)
                put("location", JsonNull)
                put("location_notified", false)
                put("pinned", false)
                put("done", false)
                put("done_at", JsonNull)
                put("source", "app")
                put("title", name)
                if (remind != null && parent == null) put("remind_at", remind)
                put("list", inList)
                put("parent_id", parent?.id)
                put("position", position)
                // The rhythm is the server's to work out (or LocalRules', with a RepeatEngine): not a field of the task yet.
                for ((k, v) in extra) if (k != "repeat") put(k, v)
            }
            val body = buildJsonObject {
                put("id", id)
                put("title", name)
                if (parent != null) put("parent_id", parent.id)
                else {
                    if (remind != null) put("remind_at", remind)
                    put("list", inList)
                }
                for ((k, v) in extra) put(k, v)
            }
            OutboxOp(type = OpType.CREATE, taskId = id, body = body.toString(), at = clock(), title = name, task = task.toString())
        }?.taskId
    }

    /**
     * Ticks a task. A plain task (with its open subtasks) is done; a repeating task moves on to its next time. Does
     * nothing when the task is already done or is on someone else's name. As `toggleDone` in store.js.
     */
    suspend fun setDone(id: String) {
        change { tx ->
            val t = tx.task(id) ?: return@change null
            if (t.done || t.deleted || claimedByOther(tx, t)) return@change null
            val rep = if (t.parentId == null) t.repeat else null
            val body = if (rep != null) {
                // The id of this tick, so undo turns back exactly this step; `at`: the moment of the tick, so a tick
                // that arrives later (offline) moves the task on from then.
                val action = newId().also { ticks[id] = it }
                buildJsonObject {
                    put("done", true)
                    put("occurrence", rep.at)
                    put("action", action)
                    put("at", IsoTime.format(clock()))
                }
            } else {
                ticks.remove(id)
                buildJsonObject {
                    put("done", true)
                    occurrenceOfParent(tx, t)
                }
            }
            update(t, body)
        }
    }

    /** Takes a tick back: a done task is open again (with the subtasks that went along), a repeating task is back on the time it had. */
    suspend fun undoDone(id: String) {
        change { tx ->
            val t = tx.task(id) ?: return@change null
            if (t.deleted || claimedByOther(tx, t)) return@change null
            val action = ticks.remove(id)
            if (action == null && !t.done && t.repeat == null) return@change null // nothing to take back
            update(t, buildJsonObject {
                put("done", false)
                if (action != null) put("undo", action) else occurrenceOfParent(tx, t)
            })
        }
    }

    /**
     * Changes fields of a task: the names and values the server's `PATCH /api/tasks/:id` takes, e.g.
     * `editTask(id) { put("title", "Call Sam") }`, `put("remind_at", JsonNull)`, `put("list", "Home")`, `put("pinned", true)`.
     */
    suspend fun editTask(id: String, fields: JsonObject) {
        if (fields.isEmpty()) return
        change { tx -> tx.task(id)?.let { update(it, fields) } }
    }

    suspend fun editTask(id: String, fields: JsonObjectBuilder.() -> Unit) = editTask(id, buildJsonObject(fields))

    /** To the trash (with its subtasks). It can be restored for a day from this phone, and from the web app's trash. */
    suspend fun deleteTask(id: String) {
        change { tx ->
            val t = tx.task(id)?.takeIf { !it.deleted } ?: return@change null
            OutboxOp(type = OpType.DELETE, taskId = id, at = clock(), title = t.title)
        }
    }

    /** Back from the trash (with the subtasks that went along). */
    suspend fun restoreTask(id: String) {
        change { tx ->
            val t = tx.task(id)?.takeIf { it.deleted } ?: return@change null
            OutboxOp(type = OpType.RESTORE, taskId = id, at = clock(), title = t.title)
        }
    }

    private fun update(t: Task, body: JsonObject) = OutboxOp(type = OpType.UPDATE, taskId = t.id, body = body.toString(), at = clock(), title = t.title)

    // ---------- notifications ----------

    /** The Firebase project this Tick pushes through (`fcm` in `GET /api/config`), or null when its owner set none up. */
    val pushConfig: Flow<PushConfig?> = store.meta(Meta.CONFIG).map { PushConfig.parse(it) }.distinctUntilChanged()

    /**
     * "In 1 hour" in a reminder: moves the reminder to [minutes] from now. The same change as `snooze` in store.js (a
     * plain edit of `remind_at`: the server then counts the reminder as not sent), so it works offline like any edit.
     */
    suspend fun snooze(id: String, minutes: Int = 60) = editTask(id) { put("remind_at", IsoTime.format(clock() + minutes * 60_000L)) }

    /**
     * Something only the server can do, asked by a button in a notification (`/api/tasks/<id>/tomorrow`,
     * `/api/shares/<id>/accept`, …): `POST` [path] with an empty body. Not queued: without a connection the answer is
     * [ApiResult.Offline] and the caller says so.
     */
    suspend fun post(path: String): ApiResult = withContext(io) {
        load()
        val account = accounts.load() ?: return@withContext ApiResult.Unauthorized(ServerError.NONE)
        engine.api.call(account.base, "POST", path, JsonObject(emptyMap()), Auth.Key(account.token))
    }

    /**
     * Tells the server where to push to this phone (`POST /api/push/fcm`): [address] is what Firebase gave, [app] the
     * application id, [locale] the language pushes should come in (`en` or `nl`). What was registered is remembered,
     * so the same call again costs no request; once a day it is said again all the same (the server writes nothing
     * for it), so an address the server lost comes back by itself.
     */
    suspend fun registerPush(address: PushAddress, app: String, locale: String?): ApiResult = withContext(io) {
        load()
        val account = accounts.load() ?: return@withContext ApiResult.Unauthorized(ServerError.NONE)
        val day = IsoTime.format(clock()).take(10)
        val mark = listOf(address.value, address.kind, app, locale.orEmpty(), day).joinToString("\n")
        if (store.read { it.meta(Meta.PUSH) } == mark) return@withContext ApiResult.Ok(200, "{}")
        val body = buildJsonObject {
            put("token", address.value)
            put("kind", address.kind)
            put("app", app)
            if (locale != null) put("locale", locale)
        }
        val res = engine.api.call(account.base, "POST", "/api/push/fcm", body, Auth.Key(account.token))
        // Only for the account that asked: a login that changed meanwhile has its own store.
        if (res is ApiResult.Ok && accounts.load() == account) store.write { it.setMeta(Meta.PUSH, mark) }
        res
    }

    /** Takes this phone's push address off the server, when one was registered (the server stopped offering push). */
    suspend fun unregisterPush() = withContext(io) {
        load()
        accounts.load()?.let { dropPush(it, Api.CONNECT_TIMEOUT_MS) }
    }

    private suspend fun dropPush(account: Account, timeoutMs: Int) {
        try {
            val token = store.read { it.meta(Meta.PUSH) }?.substringBefore('\n')?.takeIf { it.isNotEmpty() } ?: return
            val res = engine.api.call(
                account.base, "DELETE", "/api/push/fcm", buildJsonObject { put("token", token) }, Auth.Key(account.token),
                connectTimeoutMs = timeoutMs, readTimeoutMs = timeoutMs,
            )
            if (res is ApiResult.Ok || res is ApiResult.Refused) store.write { it.setMeta(Meta.PUSH, null) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The store does not open: logging out goes on.
        }
    }

    // A subtask of a repeating task: the occurrence of the parent goes along. When the tick arrives after the parent
    // was ticked elsewhere, the server does not apply it to the next occurrence.
    private fun JsonObjectBuilder.occurrenceOfParent(tx: StoreTx, t: Task) {
        t.parentId?.let(tx::task)?.repeat?.let { put("occurrence", it.at) }
    }

    // On someone else's name (the task or its parent): only that person ticks or reopens it (the server refuses others).
    private fun claimedByOther(tx: StoreTx, t: Task): Boolean {
        val by = t.json.child("claimed_by") ?: t.parentId?.let(tx::task)?.json?.child("claimed_by") ?: return false
        return by.text("id") != (accountState.value as? AccountState.LoggedIn)?.userId
    }

    /** Applies a change on the phone, queues it and starts sending it. Null when [build] found nothing to do. */
    private suspend fun change(build: (StoreTx) -> OutboxOp?): OutboxOp? {
        load()
        if (accountState.value !is AccountState.LoggedIn) return null
        var known: List<String> = emptyList()
        val op = engine.change { tx ->
            known = tx.lists().map { it.name }
            build(tx)
        } ?: return null
        send(SyncEngine.partsFor(op, known))
        return op
    }

    private fun send(parts: Parts) {
        scope.launch { engine.sync(parts) }
    }

    companion object {
        /** The room between two positions (as the server and store.js). */
        const val STEP = 1_000_000.0

        /**
         * All lists with their number of open tasks, subtasks included (`mergeLists` in `public/lists.js`). The server
         * also knows lists with only done tasks or none; counting is done on the phone's own tasks, which are ahead of
         * the server. Inbox first, the rest by name without regard to capitals.
         */
        fun mergeLists(server: List<TaskList>, open: List<Task>, done: List<Task> = emptyList()): List<TaskList> {
            val count = HashMap<String, Int>()
            for (t in open) count[t.list] = (count[t.list] ?: 0) + 1
            val known = server.associateBy { it.name }
            val names = LinkedHashSet<String>()
            server.forEach { names += it.name }
            open.forEach { names += it.list }
            done.forEach { names += it.list }
            names -= Task.INBOX
            val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
            val sorted = names.sortedWith { a, b -> collator.compare(a, b).takeIf { it != 0 } ?: a.compareTo(b) }
            return (listOf(Task.INBOX) + sorted).map { name ->
                known[name]?.copy(open = count[name] ?: 0) ?: TaskList(name, open = count[name] ?: 0)
            }
        }

        /**
         * The server's answers as layer 2 of the feature switches: `testFeatures` plus every yes/no in `GET /api/config`
         * (`voiceTasks`, `makeSmaller`, …) and in `/config.js` (`calendarFeeds`, `attachments`, `isAdmin`, …) by its JSON
         * name. `/api/config` wins where both have a name.
         */
        fun serverConfig(config: String?, web: String?): ServerConfig {
            val c = parse(config)
            val w = parse(web)
            if (c == null && w == null) return ServerConfig.NONE
            val flags = HashMap<String, Boolean>()
            for (o in listOfNotNull(w, c)) for ((k, v) in o) (v as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull?.let { flags[k] = it }
            val tests = ((c ?: w)?.get("testFeatures") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            return ServerConfig(tests.orEmpty().toSet(), flags)
        }

        /** `userName` in the stored `/config.js`; null when there is none. */
        fun userName(web: String?): String? = parse(web)?.text("userName")?.trim()?.takeIf { it.isNotEmpty() }

        private fun parse(json: String?): JsonObject? = try {
            json?.let { TickJson.parseToJsonElement(it) as? JsonObject }
        } catch (_: Exception) {
            null
        }
    }
}
