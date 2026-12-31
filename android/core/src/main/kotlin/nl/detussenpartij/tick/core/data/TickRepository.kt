package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.ai.AiHelp
import nl.detussenpartij.tick.core.account.AddressCheck
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.LoginOffers
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.account.Owner
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.account.SessionValue
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.account.TickAddress
import nl.detussenpartij.tick.core.attachments.Attachments
import nl.detussenpartij.tick.core.background.BackgroundPhoto
import nl.detussenpartij.tick.core.calendar.Calendars
import nl.detussenpartij.tick.core.calendar.OnlineCall
import nl.detussenpartij.tick.core.conditions.Conditions
import nl.detussenpartij.tick.core.places.MapAccess
import nl.detussenpartij.tick.core.places.OpenMap
import nl.detussenpartij.tick.core.places.SavedPlaces
import nl.detussenpartij.tick.core.triggers.Triggers
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.WebConfig
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.notify.MemoryPushKeyStore
import nl.detussenpartij.tick.core.notify.PushAddress
import nl.detussenpartij.tick.core.notify.PushConfig
import nl.detussenpartij.tick.core.notify.PushCrypto
import nl.detussenpartij.tick.core.notify.PushKeyring
import nl.detussenpartij.tick.core.review.ReviewData
import nl.detussenpartij.tick.core.sharing.Sharing
import nl.detussenpartij.tick.core.settings.AccountSettings
import nl.detussenpartij.tick.core.settings.Devices
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.core.sync.ListRules
import nl.detussenpartij.tick.core.sync.ListTaken
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.ServerPoints
import nl.detussenpartij.tick.core.sync.Steps
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.taskedit.DraftKeeper
import nl.detussenpartij.tick.core.taskedit.LaterChoices
import nl.detussenpartij.tick.core.web.WebAddress
import nl.detussenpartij.tick.core.web.WebLink
import nl.detussenpartij.tick.logic.TextCut
import java.io.File
import java.net.URLEncoder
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
    /** Who is logged in; everything done here is done for one login, see [SessionMark]. */
    val sessions: Sessions,
    private val store: LocalStore,
    private val engine: SyncEngine,
    private val login: Login,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** Called with true after a login (or when a stored login was found) and false after the account was forgotten. */
    private val onAccount: (loggedIn: Boolean) -> Unit = {},
    /**
     * Called after the data of an account was removed from the phone: logout, another login, or (with mayReturn) a
     * revoked key: then what was not sent is still there, for the same person.
     */
    private val onWiped: (mayReturn: Boolean) -> Unit = {},
    /** Called after the same person logged in again: everything on the phone stayed, only the key is another one. */
    private val onRenewed: () -> Unit = {},
    /** Called after every login that went through, whoever it was. */
    private val onEntered: () -> Unit = {},
    /** What features keep of a person on this phone that the server does not have (`KeepsUnsent`), also with nobody logged in. */
    private val besides: suspend (TickRepository) -> List<Unsent> = { emptyList() },
    /** Called when a stored change is about to be sent; what it gives is called when the round that takes it along is over, however that went (`Aftermath.sending`). */
    private val sending: () -> () -> Unit = { {} },
    /** Carries out what was chosen for new tasks and waits ([later]): before a logout, after what waits was sent. */
    private val carryOut: suspend (TickRepository) -> Unit = {},
    /** Asks for a round of the sync after so many ms, if the app still runs then: for a choice that is to be tried again ([later]). */
    soon: (Long) -> Unit = {},
    /** What this phone opens pushes with: made when push is registered, gone when the login ends. */
    private val pushKeys: PushKeyring = PushKeyring(MemoryPushKeyStore(), clock),
) {
    private val accountState = MutableStateFlow<AccountState>(AccountState.Loading)
    private val appKey = MutableStateFlow(false)
    private val loading = Mutex()
    @Volatile private var loaded = false

    // Ticks of repeating tasks made in this run of the app: task id -> the id of that tick, so undo turns back exactly
    // that step (`justDone` in store.js).
    private val ticks = ConcurrentHashMap<String, String>()

    init {
        sessions.onEnd(ticks::clear)
        engine.onUnauthorized = { mark, token -> revoked(mark, token) }
        engine.onUserKnown = { mark -> mark.ifLive { mark.account?.let { accountState.value = AccountState.LoggedIn(it.base, it.userId) } } }
    }

    // ---------- reading ----------

    /** Who is logged in. [AccountState.Loading] for the first moments after the app starts. */
    val account: StateFlow<AccountState> = accountState

    /**
     * Is the login the key of the app itself ([Account.opensWebPages])? Such a key may open the Tick's own pages in
     * the app and change the settings of the account. False for a login from before the app got that key and for a
     * pasted key: a screen then offers to log in again (see [webLink] and [settings]).
     */
    val appLogin: StateFlow<Boolean> = appKey

    /** Is there a map to pick a place on, and if not, why. */
    val mapAccess: Flow<MapAccess> =
        combine(appKey, store.meta(Meta.CONFIG), store.meta(Meta.WEB_CONFIG), store.meta(Meta.OPEN_MAP)) { app, config, web, open ->
            MapAccess.of(app, serverConfig(config, web).flags[MapAccess.SERVER_FLAG] ?: if (config == null) null else false, OpenMap.kept(open))
        }.distinctUntilChanged().flowOn(io)

    /** Which map [mapAccess] is about: the page without a login ([OpenMap]), or false for the one behind it. */
    val openMap: Flow<Boolean> = store.meta(Meta.OPEN_MAP).map(OpenMap::kept).distinctUntilChanged().flowOn(io)

    /**
     * The page of [openMap] was not there (a server that was put back to an older version). Asks the Tick again and keeps
     * what it says; [mapAccess] and [openMap] follow. True when it has that map no more; false when it says it has, or
     * says nothing.
     */
    suspend fun openMapMissing(): Boolean = withContext(io) {
        val mark = sessions.mark() ?: return@withContext false
        val there = OpenMap.said(engine.api.call(mark, "GET", OpenMap.ASK)) ?: return@withContext false
        store.write(mark) { it.setMeta(Meta.OPEN_MAP, OpenMap.keep(there)) }
        !there
    }

    /** The open tasks (subtasks included, the trash not), in the order of the list: pinned first, then by position. */
    val openTasks: Flow<List<Task>> = store.openTasks()

    /** The tasks done most recently (at most [SyncEngine.DONE_LIMIT] from the server), newest first. */
    val recentlyDone: Flow<List<Task>> = store.doneTasks()

    /** The lists with their number of open tasks, Inbox first, then by name. */
    val lists: Flow<List<TaskList>> =
        combine(store.lists(), store.openTasks(), store.doneTasks(), MergedLists(sessions)::of).distinctUntilChanged().flowOn(io)

    /** Last sync, offline, errors, changes that wait or were set aside. */
    val syncState: Flow<SyncState> = engine.state

    /** What the server allows (layer 2 of the feature switches); [ServerConfig.NONE] until the first answer. */
    val serverConfig: Flow<ServerConfig> =
        combine(store.meta(Meta.CONFIG), store.meta(Meta.WEB_CONFIG), store.meta(Sharing.KEY), store.meta(Meta.OWNER)) { config, web, sharing, owner ->
            // Sharing has no switch on the server: the phone works out whether there is anyone to share with.
            serverConfig(config, web).let { if (Sharing.possible(sharing, web, owner)) it.copy(flags = it.flags + (Sharing.FLAG to true)) else it }
        }.distinctUntilChanged().flowOn(io)

    /** The time zone Tick counts in: the server's setting, or the phone's own zone until the server said. */
    val timeZone: Flow<ZoneId> = store.meta(Meta.ZONE).map { WebConfig.zone(it) ?: ZoneId.systemDefault() }.distinctUntilChanged()

    /** The name of who is logged in, as the server gave it with its settings; null until then. */
    val userName: Flow<String?> = store.meta(Meta.WEB_CONFIG).map { userName(it) }.distinctUntilChanged()

    /** The settings of the server a date needs: the first day of the week and the time of a date without a time. */
    val dayPrefs: Flow<DayPrefs> = store.meta(Meta.WEB_CONFIG).map { DayPrefs.of(it) }.distinctUntilChanged()

    /** Whether this account ever had a task: what an empty list says, and the tips for a new account. */
    val firstUse: Flow<FirstUse> = store.meta(Meta.FIRST_USE).map(FirstUse::of).distinctUntilChanged()

    /** A task was opened on this phone: ends [FirstUse.TIP]. */
    suspend fun taskOpened() {
        val mark = sessions.mark() ?: return
        if (store.read { FirstUse.of(it) } == FirstUse.TIP) store.write(mark, FirstUse::opened)
    }

    /** The task with this id as the phone has it now (open, done or in the trash), or null. */
    suspend fun task(id: String): Task? = store.read { it.task(id) }

    // ---------- the account ----------

    /** Reads the stored login. Done by `TickCore.start`; every other function here does it first when needed. */
    suspend fun load() {
        if (loaded) return
        loading.withLock {
            if (loaded) return
            withContext(io) {
                val mark = sessions.current()
                val stored = mark?.account
                // Before the first screen, so the card for a new task stands open in its first frame.
                if (mark != null) drafts.load(mark)
                appKey.value = stored?.opensWebPages == true
                accountState.value = stored?.let { AccountState.LoggedIn(it.base, it.userId) } ?: AccountState.LoggedOut(sessions.base())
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
            if (it is AddressCheck.Ok && sessions.current() == null) {
                sessions.setBase(it.base)
                accountState.value = AccountState.LoggedOut(it.base)
            }
        }
    }

    /**
     * Logs in with email address and password on the Tick at [base] (from [checkAddress], or the build's own address).
     * On [LoginResult.Ok] the account is stored, [account] says logged in, and the first sync has started.
     *
     * For this and every other way of logging in: the same person on the same Tick keeps everything the phone has
     * (tasks, what was not sent, what was set aside, drafts, settings); only the key is new. Anybody else starts
     * clean, and when something would be lost by that (changes, or what features keep, see [unsentBesides]) the answer
     * is [LoginResult.WouldLose] first.
     */
    suspend fun loginWithPassword(base: String, email: String, password: String): LoginResult =
        logIn(base) { origin, oldKey -> enter(login.openWithPassword(origin, email, password), oldKey) }

    /** What the Tick at [base] offers before logging in (making an account, a forgotten password, the demo). */
    suspend fun loginOffers(base: String): LoginOffers = withContext(io) { login.offers(base) }

    /**
     * Logs in with the session the Tick's own page made inside the app (an account was made in the page host without
     * a session): the session is traded for the app's own key and ended, as [loginWithPassword] does after its first
     * step. [cookie] is what `WebHost.sessionCookie` read for [base]; it is used for this one exchange, sent to
     * [base] only, and never stored or logged. On [LoginResult.Ok] the account is stored and the first sync started.
     */
    suspend fun loginWithWebSession(base: String, cookie: String): LoginResult =
        logIn(base) { origin, oldKey -> enter(login.openWithSession(origin, cookie), oldKey) }

    /** Logs in with an API key made in the web app (the fallback when the password way is not possible). */
    suspend fun loginWithKey(base: String, key: String): LoginResult = logIn(base) { origin, _ -> accept(login.withKey(origin, key)) }

    /**
     * Logs in with a pairing code from a link of the web app (`tick://pair?code=…&base=…`), as the old app's
     * PairActivity did. The key this phone holds goes along as `old_key` only when [base] is the Tick it is on now
     * (never to another server). Whose code it is shows only once it is used, and the server has ended the old key by
     * then: after a [loginCancel] of a code of somebody else on the same Tick, the phone is logged out, with what was
     * not sent still on it.
     */
    suspend fun loginWithPairCode(base: String, code: String): LoginResult =
        logIn(base) { origin, oldKey -> accept(login.withPairCode(origin, code, oldKey), replaced = oldKey, made = true) }

    /**
     * After [LoginResult.WouldLose]: the person agreed to losing [agreed] changes and [others] of what features keep
     * ([LoginResult.WouldLose.others]). When there is more by now: asked again.
     */
    suspend fun loginAnyway(agreed: Int, others: Int = 0): LoginResult = finish {
        switching.withLock {
            val held = pending
            pending = null
            loginQuestion = null
            when (held) {
                null -> LoginResult.Failed(0, ServerError.NONE)
                is Pending.Key -> accept(LoginResult.Ok(held.account), agreed, others, held.replaced, held.made)
                is Pending.Session -> {
                    val holder = holder()
                    if (holder.exceeds(agreed, others)) wouldLose(held, holder, holder.whose(held.account))
                    else accept(login.enter(held.door, held.oldKey), agreed, others, held.oldKey, made = true)
                }
            }
        }
    }

    /** After [LoginResult.WouldLose]: the person went back. Everything on the phone stays as it was. */
    suspend fun loginCancel() = finish {
        switching.withLock { drop() }
        // A pairing code may have ended the key this phone had: find that out now, not in a quarter of an hour.
        if (sessions.current() != null) scope.launch { engine.sync(Parts.TASKS, byUser = true) }
        Unit
    }

    // One change of login at a time: a key that turns out to be revoked while its successor is being made waits for the outcome.
    private val switching = Mutex()

    /** A login that waits for the answer to [LoginResult.WouldLose]; in memory only. */
    private sealed interface Pending {
        val account: Account

        /** The session is open on the server, no key was made yet. */
        class Session(val door: Login.Door.Open, val oldKey: String?, override val account: Account) : Pending

        /** The key is there. [replaced]: the key of this phone the server ended for it; [made]: it was made for this login, not pasted. */
        class Key(override val account: Account, val replaced: String?, val made: Boolean) : Pending
    }

    @Volatile private var pending: Pending? = null

    /** A login waits for the answer to [LoginResult.WouldLose]. Not any more when the app was stopped meanwhile: everything is as it was then. */
    val loginWaits: Boolean get() = pending != null

    /** What is asked about the login that waits ([loginWaits]); null when none does. */
    @Volatile var loginQuestion: LoginResult.WouldLose? = null
        private set

    /** The task that is being made, kept on the phone until it is saved or thrown away. */
    val drafts = DraftKeeper(store, scope)

    /** What was chosen for new tasks and is a call of its own, until the server has it. */
    val later = LaterChoices(store, sessions, soon)

    internal fun now(): Long = clock()

    internal suspend fun <T> offMain(work: suspend () -> T): T = withContext(io) { work() }

    /** What features keep of a person on this phone that the server does not have, of whoever was here last when nobody is logged in. */
    suspend fun unsentBesides(): List<Unsent> = withContext(io) { besides(this@TickRepository) }

    private fun drop() {
        when (val held = pending) {
            null -> Unit
            is Pending.Session -> login.leave(held.door)
            // A key that was pasted is the person's own: it stays.
            is Pending.Key -> if (held.made) login.end(held.account)
        }
        pending = null
        loginQuestion = null
    }

    /**
     * Does [work] to its end and waits for it, also when the screen that asked goes away half-way: a login or logout
     * that stops there leaves the server and the phone each with another half. A round too: the page that removed the
     * account asks for one and closes, and the 401 of that round is what empties the phone. Who asked may stop waiting.
     */
    private suspend fun <T> finish(work: suspend () -> T): T = scope.async(io) { work() }.await()

    /**
     * Whose data the phone holds ([Meta.OWNER], or the stored login while the database says less), and how much of it was
     * not sent: changes ([unsent]), and what features keep ([besides]).
     */
    private class Holder(val owner: String?, val unsent: Int, val besides: List<Unsent>) {
        fun whose(account: Account): Owner.Whose = Owner.whose(owner, account)

        /** Is there more than somebody agreed to lose? */
        fun exceeds(changes: Int, others: Int): Boolean = unsent > changes || besides.sumOf { it.count } > others
    }

    private suspend fun holder(): Holder {
        val (kept, unsent) = store.read { it.meta(Meta.OWNER) to it.ops().size }
        val stored = sessions.current()?.account
        val known = when {
            stored == null -> kept
            kept == null || Owner.whose(kept, stored.copy(userId = "")) != Owner.Whose.OTHER && kept.endsWith("|") -> Owner.of(stored)
            else -> kept
        }
        return Holder(known, unsent, besides(this))
    }

    private suspend fun logIn(base: String, how: suspend (origin: String, oldKey: String?) -> LoginResult): LoginResult {
        val origin = TickAddress.normalize(base) ?: return LoginResult.Failed(0, ServerError.NONE)
        val asker = currentCoroutineContext()[Job]
        return finish {
            load()
            switching.withLock {
                drop()
                val mark = sessions.current()
                val before = mark?.account?.takeIf { (TickAddress.normalize(it.base) ?: it.base) == origin }
                // A login from before the server said whose it is: ask that now, while its key still works. Without an
                // answer nothing changes; then it is not known whether this is the same person.
                if (before != null && before.userId.isEmpty()) {
                    val known = (login.whose(origin, before.token) as? LoginResult.Ok)?.account?.takeIf { it.userId.isNotEmpty() }
                    if (known != null) store.write(mark) { it.setMeta(Meta.OWNER, Owner.of(known)) }
                }
                // The screen went while the server was answering: nobody is there for the question any more.
                how(origin, before?.token).also { if (asker?.isActive == false) drop() }
            }
        }
    }

    // A session of the server becomes a login. Whose it is, is asked before the key is made (that ends the old one),
    // and only when something could be lost.
    private suspend fun enter(door: Login.Door, oldKey: String?): LoginResult {
        if (door !is Login.Door.Open) return (door as Login.Door.Closed).why
        val holder = holder()
        if (holder.exceeds(0, 0)) {
            val who = login.whose(door)
            if (who !is LoginResult.Ok) {
                login.leave(door)
                return who
            }
            val whose = holder.whose(who.account)
            if (whose != Owner.Whose.SAME) return wouldLose(Pending.Session(door, oldKey, who.account), holder, whose)
        }
        return accept(login.enter(door, oldKey), replaced = oldKey, made = true)
    }

    private fun wouldLose(login: Pending, holder: Holder, whose: Owner.Whose): LoginResult {
        pending = login
        return LoginResult.WouldLose(holder.unsent, sure = whose == Owner.Whose.OTHER, holder.besides).also { loginQuestion = it }
    }

    /**
     * The one place a login ends in, whatever way it came: the same person goes on, anybody else starts clean.
     *
     * @param agreed how many changes, and [others] how much of what features keep, the person agreed to lose.
     * @param replaced the key of this phone that went along with the login: the server ended it. Any other key the
     *   phone had is ended here, on its own server.
     * @param made the key was made for this login (and ends again when the login is called off).
     */
    private suspend fun accept(result: LoginResult, agreed: Int = 0, others: Int = 0, replaced: String? = null, made: Boolean = false): LoginResult {
        val old = sessions.current()
        val before = old?.account
        var account = (result as? LoginResult.Ok)?.account ?: return result
        // An older server does not say with the key whose it is.
        if (account.userId.isEmpty()) (login.whose(account.base, account.token) as? LoginResult.Ok)?.let { account = account.copy(userId = it.account.userId) }
        val holder = holder()
        val whose = holder.whose(account)
        if (whose == Owner.Whose.SAME) {
            // The mark stays when the login was still there: work under way goes on, with the new key.
            val mark = if (old != null && sessions.renew(old, account)) old else sessions.begin(account).also { drafts.load(it) }
            store.write(mark) {
                it.setMeta(Meta.OWNER, Owner.of(account))
                // The server dropped the push address together with the old key: say it again with the new one.
                it.setMeta(Meta.PUSH, null)
                it.setMeta(Meta.PUSH_REFUSED, null)
            }
            onRenewed()
        } else {
            if (holder.exceeds(agreed, others)) return wouldLose(Pending.Key(account, replaced, made), holder, whose)
            // In this order: first nothing of the old login may be written any more, then its data goes, then the new one begins.
            if (!ends(agreed, mayReturn = false)) return wouldLose(Pending.Key(account, replaced, made), holder(), whose)
            pushKeys.clear()
            store.wipe(owner = Owner.of(account))
            onWiped(false)
            drafts.load(sessions.begin(account))
        }
        engine.loadSettings()
        appKey.value = account.opensWebPages
        accountState.value = AccountState.LoggedIn(account.base, account.userId)
        onAccount(true)
        onEntered()
        // Only now that the new login is there. Without an answer the old key stays in the list of devices of that Tick.
        if (before != null && before.token != account.token && before.token != replaced) scope.launch(io) { login.end(before) }
        scope.launch { engine.sync(Parts.ALL, byUser = true) }
        return LoginResult.Ok(account)
    }

    /**
     * Ends the login that is there: nothing starts, is sent or written for it any more. False when the phone holds more
     * changes that were not sent than somebody [agreed] to lose (one was added in this very moment): then it goes on.
     */
    private suspend fun ends(agreed: Int, mayReturn: Boolean): Boolean = store.ifUnsentAtMost(agreed) { sessions.end(mayReturn) }

    /**
     * Logs out on this phone: the key, the tasks, the outbox and the stored settings of the server go; the address and
     * what belongs to the phone (the user's feature switches) stay. What waits is sent first, when that goes quickly.
     * The key is ended on the server too; when that does not work, [AccountState.LoggedOut.keyLeft] says so.
     *
     * Goes on to its end when the screen that asked goes away; [leaving] says it is busy. Takes a moment at most,
     * also without a connection ([SEND_FIRST_MS], [END_KEY_MS]).
     *
     * [agreed] is how many changes that were not sent the person agreed to lose ([SyncState.unsent] as the question
     * showed it). When there are more, nothing happens and this is false: ask again.
     */
    suspend fun logout(agreed: Int): Boolean = finish {
        leavingState.value = true
        try {
            load()
            if (sessions.current() != null && (store.read { tx -> tx.ops().any { it.waiting } } || later.all().isNotEmpty())) atMost(SEND_FIRST_MS) {
                if (engine.sync(Parts.NONE, byUser = true) == SyncResult.Ok) carryOut(this)
            }
            switching.withLock {
                drop()
                // The server took the key back in this very moment: the phone is logged out, what was not sent is kept.
                val account = sessions.current()?.account ?: return@withLock true
                val push = pushToken()
                if (!ends(agreed, mayReturn = false)) return@withLock false
                // First of all: a push that still comes cannot be opened any more, also when the app is ended right here.
                withContext(io) { pushKeys.clear() }
                val ending = scope.async(io) { endKey(account, push) }
                val ended = withTimeoutOrNull(END_KEY_MS) { ending.await() } ?: Login.Ended.UNKNOWN
                sessions.forget()
                store.wipe()
                loggedOut(mayReturn = false, keyLeft = ended != Login.Ended.YES)
                // The answer may still come: then there is nothing left to say.
                if (ended == Login.Ended.UNKNOWN) scope.launch {
                    if (ending.await() == Login.Ended.YES) accountState.update { if (it is AccountState.LoggedOut) it.copy(keyLeft = false) else it }
                }
                true
            }
        } finally {
            leavingState.value = false
        }
    }

    private val leavingState = MutableStateFlow(false)

    /** Logging out is busy. */
    val leaving: StateFlow<Boolean> = leavingState

    /** Ends the key of [account] on its server; a server that cannot do that at least forgets the push address. */
    private fun endKey(account: Account, push: String?): Login.Ended =
        login.end(account).also { if (it == Login.Ended.NO && push != null) login.dropPush(account, push) }

    /** Waits for [work] no longer than [ms]; it goes on by itself after that. */
    private suspend fun atMost(ms: Long, work: suspend () -> Unit) {
        val job = scope.launch { work() }
        withTimeoutOrNull(ms) { job.join() }
    }

    /**
     * The server no longer takes the key [token] of [mark]: nobody chose to log out. The login and the tasks go from
     * the phone; what was not sent stays in the outbox for when the same person logs in again
     * ([LocalStore.wipeButUnsent]). When another login or another key took its place meanwhile, nothing happens.
     */
    private suspend fun revoked(mark: SessionMark, token: String) = switching.withLock {
        if (mark.account?.token != token) return@withLock
        drafts.write() // the last letters too: the same person goes on with it
        sessions.end(mayReturn = true)
        withContext(io) { pushKeys.clear() }
        sessions.forget()
        store.wipeButUnsent()
        loggedOut(mayReturn = true)
    }

    private fun loggedOut(mayReturn: Boolean, keyLeft: Boolean = false) {
        onWiped(mayReturn)
        appKey.value = false
        accountState.value = AccountState.LoggedOut(sessions.base(), keyLeft)
        onAccount(false)
    }

    // ---------- web pages ----------

    /**
     * A one-time link that opens the Tick's own page [path] inside the app, already logged in
     * (`POST /api/app/weblogin`; the page host of `core/web` opens it). The link works once, within a minute, and is
     * always on the address the app is logged in to.
     *
     * [path] comes from a fixed list in the code of a feature; a path that is not on the Tick itself is not sent.
     * A login that cannot open web pages (made before the app could, or with a pasted key) gives
     * [WebLink.NeedsLogin] without asking the server; so does a server that says this key may not.
     */
    suspend fun webLink(path: String): WebLink = withContext(io) {
        load()
        val mark = sessions.mark() ?: return@withContext WebLink.Failed
        val account = mark.account ?: return@withContext WebLink.Failed
        if (!WebAddress.isOwnPath(path)) return@withContext WebLink.Failed
        if (!account.opensWebPages) return@withContext WebLink.NeedsLogin
        when (val res = engine.api.call(mark, "POST", "/api/app/weblogin", buildJsonObject { put("path", path) })) {
            // The server answers the link as a path; the app puts it behind the address it is logged in to itself, so
            // where the page host goes never depends on an address in an answer. And only a link as the server makes them.
            is ApiResult.Ok -> res.obj?.text("link")?.takeIf { it.startsWith(WebAddress.LINK_PATH) }?.let { account.base + it }
                ?.takeIf { WebAddress.isLoginLink(account.base, it) }?.let { WebLink.Ok(it) } ?: WebLink.Failed
            ApiResult.Offline -> WebLink.Offline
            is ApiResult.Refused -> if (res.error.key == APP_KEY_ONLY) WebLink.NeedsLogin else WebLink.Failed
            is ApiResult.Failed -> WebLink.Failed
            is ApiResult.Unauthorized -> {
                // The key was revoked: a sync finds that out the usual way and forgets the account.
                scope.launch { engine.sync(Parts.TASKS) }
                WebLink.Failed
            }
        }
    }

    // ---------- sync ----------

    /** The user asked for fresh data: sends what waits and fetches everything. Returns when that round has ended. */
    suspend fun refresh(): SyncResult = finish {
        load()
        engine.sync(Parts.ALL, byUser = true)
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
     *
     * [subtasks] come under it in the same step. [draft]: it was made in the composer, whose stored draft goes in that step
     * too ([DraftKeeper]). [later]: what was chosen for it that is a call of its own (the `@` fields of the draft), kept
     * until the server has it ([LaterChoices]). So the app can be ended at any moment: all of it is there, or the draft
     * still is.
     */
    suspend fun addTask(
        title: String,
        list: String = Task.INBOX,
        remindAt: Instant? = null,
        parentId: String? = null,
        more: JsonObject = JsonObject(emptyMap()),
        subtasks: List<String> = emptyList(),
        draft: Boolean = false,
        later: Map<String, JsonElement> = emptyMap(),
    ): String? {
        val name = title.trim()
        if (name.isEmpty()) return null
        return change({ tx -> newTask(tx, name, list, remindAt, parentId, more) }) { tx, mark, task, add ->
            for (sub in subtasks) sub.trim().takeIf { it.isNotEmpty() }?.let { add(newTask(tx, it, parentId = task.taskId)) }
            this.later.into(tx, task.taskId, later)
            if (draft) drafts.into(tx, mark)
        }?.taskId
    }

    private fun newTask(tx: StoreTx, name: String, list: String = Task.INBOX, remindAt: Instant? = null, parentId: String? = null, more: JsonObject = JsonObject(emptyMap())): OutboxOp? {
        val extra = more.filterValues { it !is JsonNull && !(it is JsonPrimitive && it.isString && it.content.isEmpty()) }
        val id = newId()
        val parent = parentId?.let(tx::task)
        if (parentId != null && parent == null) return null
        FirstUse.added(tx)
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
        return OutboxOp(type = OpType.CREATE, taskId = id, body = body.toString(), at = clock(), title = name, task = task.toString())
    }

    /**
     * Ticks a task. A plain task (with its open subtasks) is done; a repeating task moves on to its next time. Does
     * nothing when the task is already done or is on someone else's name. As `toggleDone` in store.js.
     *
     * @param occurrence the time (`repeat.at`) of the repeating task the user saw when they ticked: a notification, a
     *   widget or a screen can be behind. When the task has moved on since, nothing happens: the next time is still to do.
     * @return false when nothing happened.
     */
    suspend fun setDone(id: String, occurrence: String? = null): Boolean =
        change { tx ->
            val t = tx.task(id) ?: return@change null
            if (t.done || t.deleted || claimedByOther(tx, t) || movedOn(tx, t, occurrence)) return@change null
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
        } != null

    /** Takes a tick back: a done task is open again (with the subtasks that went along), a repeating task is back on the time it had. */
    suspend fun undoDone(id: String) {
        change { tx -> tx.task(id)?.let { reopen(tx, it) } }
    }

    /**
     * As [undoDone], for a done task the server found for a search ([searchDone]): the phone only keeps what was done
     * recently, so it may not have this one. Then it is kept first, and it is an open task from here on.
     */
    suspend fun undoDone(found: Task) {
        change { tx ->
            val t = tx.task(found.id) ?: found.takeIf { it.done && !it.deleted }?.also(tx::putTask) ?: return@change null
            reopen(tx, t)
        }
    }

    private fun reopen(tx: StoreTx, t: Task): OutboxOp? {
        if (t.deleted || claimedByOther(tx, t)) return null
        // The app was stopped since the tick (the widget still offers Undo then): the stored step says which tick it was.
        val action = ticks.remove(t.id) ?: t.repeat?.takeIf { !t.done }?.let { rep -> Steps.read(tx)[t.id]?.takeIf { it.next == rep.at }?.action }
        if (action == null && !t.done && t.repeat == null) return null // nothing to take back
        return update(t, buildJsonObject {
            put("done", false)
            if (action != null) put("undo", action) else occurrenceOfParent(tx, t)
        })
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

    // ---------- order, pin and lists: queued like any change, so they work without a connection ----------

    /** Moves a task (its open subtasks go along) to [list]. False when it is there already or does not exist. */
    suspend fun moveToList(id: String, list: String): Boolean {
        val to = ListRules.norm(list)
        return change { tx -> tx.task(id)?.takeIf { it.list != to }?.let { update(it, buildJsonObject { put("list", to) }) } } != null
    }

    /** Puts a task at [position] among its neighbours; [Positions.between] works out the number as the web app does. */
    suspend fun setPosition(id: String, position: Double) {
        change { tx -> tx.task(id)?.takeIf { it.position != position }?.let { update(it, buildJsonObject { put("position", position) }) } }
    }

    /** Pins a task to the top of its list, or lets it go. Only top-level tasks pin (the server refuses a subtask). */
    suspend fun setPinned(id: String, pinned: Boolean) {
        change { tx -> tx.task(id)?.takeIf { it.parentId == null && it.pinned != pinned }?.let { update(it, buildJsonObject { put("pinned", pinned) }) } }
    }

    /**
     * Makes the list [name] (`createList` in store.js): it is there at once, also while empty, and the server keeps it.
     * Returns the name that is in use: when a list with this name exists (capitals aside), that spelling. Null: logged out.
     */
    suspend fun createList(name: String): String? {
        val fresh = TextCut.to(ListRules.norm(name), ListRules.MAX_NAME)
        var known: String? = null
        val op = change { tx ->
            known = ListRules.find(listNames(tx), fresh)
            if (known != null) null else listOp(OpType.LIST_CREATE, fresh) { put("name", fresh) }
        }
        return known ?: op?.let { fresh }
    }

    /**
     * Gives the list [from] the name [to]. When another list has that name already (capitals aside) the two become
     * one, under the spelling that was there (`renameList` after the question in listmenu.js). Returns the name the
     * tasks are under now; null when nothing changed (Inbox, the same name, logged out).
     */
    suspend fun renameList(from: String, to: String): String? {
        if (from == Task.INBOX) return null
        val wanted = TextCut.to(ListRules.norm(to), ListRules.MAX_NAME)
        var name: String? = null
        change { tx ->
            val target = ListRules.find(listNames(tx).filter { it != from }, wanted) ?: wanted
            if (target == from) return@change null
            name = target
            listOp(OpType.LIST_RENAME, from) {
                put("from", from)
                put("to", target)
            }
        } ?: return null
        return name
    }

    /** Removes the list [name]: its tasks go to Inbox, or [withTasks] to the trash (done ones too). Not for Inbox. */
    suspend fun deleteList(name: String, withTasks: Boolean): Boolean {
        if (name == Task.INBOX) return false
        return change {
            listOp(OpType.LIST_DELETE, name) {
                put("name", name)
                put("tasks", if (withTasks) ListRules.WITH_TASKS else ListRules.TO_INBOX)
            }
        } != null
    }

    private fun listOp(type: OpType, title: String, body: JsonObjectBuilder.() -> Unit) =
        OutboxOp(type = type, taskId = "", body = buildJsonObject(body).toString(), at = clock(), title = title)

    // Every list name the phone knows: Inbox, the lists the server gave or that were made here, and those of the tasks.
    private fun listNames(tx: StoreTx): List<String> {
        val names = LinkedHashSet<String>()
        names += Task.INBOX
        tx.lists().forEach { names += it.name }
        tx.allTasks().forEach { if (!it.deleted) names += it.list }
        return names.toList()
    }

    // ---------- only with a connection, as in the web app: clearing done tasks, the trash, searching done tasks ----------

    /**
     * The completed tasks of the list [name] as the server has them, all of them (the phone keeps the newest hundred of
     * all lists): what "Clear completed tasks" is about, so the question can say how many and the answer is about those.
     */
    suspend fun completedIn(name: String): DoneSearch = withContext(io) {
        load()
        val mark = sessions.mark() ?: return@withContext DoneSearch.Failed
        val found = LinkedHashMap<String, Task>()
        var offset = 0
        while (true) {
            val path = "/api/tasks?done=1&limit=$CLEAR_PAGE&offset=$offset&list=" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")
            val page = when (val res = engine.api.call(mark, "GET", path)) {
                is ApiResult.Ok -> res.array ?: return@withContext DoneSearch.Failed
                ApiResult.Offline -> return@withContext DoneSearch.Offline
                else -> return@withContext DoneSearch.Failed
            }
            for (t in answered(page)) if (t.parentId == null) found[t.id] = t
            if (page.size < CLEAR_PAGE) break
            offset += page.size
        }
        DoneSearch.Page(found.values.toList(), more = false)
    }

    /**
     * Moves the done tasks [seen] of the list [name] to the trash (`clearDone` in store.js: `POST /api/lists/clear-done`):
     * those the person had in front of them, not what was ticked elsewhere since. An older Tick cannot be told which
     * ([ServerPoints.seenIds]) and clears the whole list. Not queued. [Online.Ok.count] is how many went.
     */
    suspend fun clearDone(name: String, seen: Collection<String>): Online = online.work { mark ->
        settled(mark) { it.type == OpType.RESTORE || it.type.isList || (it.type == OpType.UPDATE && ("done" in it.bodyJson || "list" in it.bodyJson)) }?.let { return@work it }
        val (points, id) = store.read { tx -> ServerPoints.of(tx) to tx.lists().firstOrNull { it.name == name }?.id }
        val body = buildJsonObject {
            put("name", name)
            if (points.listIds && id != null) put(ServerPoints.ID, id)
        }
        var gone = 0
        val res = inParts(points, seen, body) { ids ->
            online("POST", "/api/lists/clear-done", ids) { res ->
                val sent = (ids["ids"] as? JsonArray)?.mapTo(HashSet()) { (it as JsonPrimitive).content }
                store.write(this) { tx ->
                    for (t in tx.allTasks()) if (t.done && !t.deleted && (t.id in sent.orEmpty() || t.parentId in sent.orEmpty())) tx.removeTask(t.id)
                }
                sharing.cleared(this, name, sent)
                count(res).also { gone += it }
            }
        }
        if (gone > 0) engine.sync(Parts.CHANGED, byUser = true)
        res
    }

    // How many tasks an answer says it was about.
    private fun count(res: ApiResult.Ok): Int = res.obj?.get("deleted")?.let { (it as? JsonPrimitive)?.content?.toIntOrNull() } ?: 0

    /**
     * Sends [body] with [seen] as `ids`: at most [ServerPoints.MAX_SEEN] in one request, more in several, one after the
     * other; it stops at the first that does not go through (what went, went). Without [ServerPoints.seenIds] once, without ids.
     */
    private suspend fun inParts(points: ServerPoints, seen: Collection<String>, body: JsonObject, ask: suspend (JsonObject) -> Online): Online {
        if (!points.seenIds) return ask(body)
        var all = 0
        for (part in seen.distinct().chunked(ServerPoints.MAX_SEEN)) {
            val res = ask(JsonObject(body + ("ids" to JsonArray(part.map(::JsonPrimitive)))))
            if (res !is Online.Ok) return res
            all += res.count
        }
        return Online.Ok(all)
    }

    /**
     * Changes of this phone that a call outside the queue depends on ([matters]) go to the server first: a task that
     * was just put back must not be deleted with the trash, nor one that was just opened again be cleared. Null: nothing of the kind
     * waits (any more). Otherwise nothing is to be done now: no connection, or the server does not take them yet ([CHANGE_WAITS]).
     */
    private suspend fun settled(mark: SessionMark, matters: (OutboxOp) -> Boolean): Online? {
        suspend fun waits() = store.read { tx -> tx.ops().any { it.waiting && matters(it) } }
        if (!mark.live) return Online.Refused(null, null)
        if (!waits()) return null
        val res = engine.sync(Parts.NONE, byUser = true)
        return if (!waits()) null else if (res == SyncResult.Offline) Online.Offline else Online.Refused(CHANGE_WAITS, null)
    }

    private val trashState = SessionValue(sessions, TrashState())

    /** The trash as it was fetched last ([loadTrash]); kept while the app runs, so opening it again shows it at once. */
    val trash: StateFlow<TrashState> = trashState.flow

    /** Fetches the trash (`loadTrash` in store.js: the newest 200 deleted tasks, subtasks included). */
    suspend fun loadTrash(): TrashState = withContext(io) {
        load()
        val mark = sessions.mark() ?: return@withContext TrashState()
        trashState.update(mark) { it.copy(status = TrashState.Status.LOADING) }
        val res = engine.api.call(mark, "GET", "/api/tasks?deleted=1&limit=$TRASH_LIMIT")
        // What was put back on this phone and is still on its way to the server is in the trash there, not here.
        val back = store.read { tx -> tx.ops().filter { it.waiting && it.type == OpType.RESTORE }.mapTo(HashSet()) { it.taskId } }
        val tasks = (res as? ApiResult.Ok)?.array?.let(::answered)?.filter { it.id !in back && it.parentId !in back }
        trashState.update(mark) {
            when {
                tasks != null -> TrashState(TrashState.Status.OK, tasks)
                res == ApiResult.Offline -> it.copy(status = TrashState.Status.OFFLINE)
                else -> it.copy(status = TrashState.Status.ERROR)
            }
        }
        trashState.value
    }

    /**
     * Puts a task from the trash back (with what went along). A task this phone deleted itself goes back through the
     * queue, after its delete, and so also works without a connection; any other one needs the server now.
     */
    suspend fun restoreFromTrash(id: String): Online = sessions.work { mark ->
        if (store.read { it.task(id)?.deleted } == true) {
            restoreTask(id)
            trashState.update(mark) { it.without(id) }
            return@work Online.Ok()
        }
        online("POST", "/api/tasks/" + URLEncoder.encode(id, "UTF-8") + "/restore", JsonObject(emptyMap())) {
            trashState.update(this) { it.without(id) }
            engine.sync(Parts.CHANGED, byUser = true)
            1
        }
    }

    /** Deletes a task in the trash for good (`purgeTask` in store.js). */
    suspend fun purgeTask(id: String): Online = online.work { mark ->
        settled(mark) { it.type == OpType.RESTORE } ?: online("DELETE", "/api/tasks/" + URLEncoder.encode(id, "UTF-8") + "?purge=1", null) {
            trashState.update(this) { it.without(id) }
            store.write(this) { tx -> purge(tx) { it == id } }
            1
        }
    }

    // Off the phone: the deleted tasks [which] is about, with their subtasks.
    private fun purge(tx: StoreTx, which: (String) -> Boolean) {
        tx.allTasks().filter { t -> t.deleted && (which(t.id) || t.parentId?.let(which) == true) }.forEach { tx.removeTask(it.id) }
    }

    /**
     * Deletes the tasks [seen] in the trash for good (`emptyTrash` in store.js), then fetches what is left: tasks of
     * others, what was deleted elsewhere since the screen was filled, and what did not fit on it ([TRASH_LIMIT]). The web app asks
     * for everything when its page is full; here only what was on the screen goes, also then. An older Tick cannot be
     * told which ([ServerPoints.seenIds]) and empties all of it.
     */
    suspend fun emptyTrash(seen: Collection<String>): Online = online.work { mark ->
        settled(mark) { it.type == OpType.RESTORE }?.let { return@work it }
        val points = store.read { ServerPoints.of(it) }
        val res = inParts(points, seen, JsonObject(emptyMap())) { ids ->
            online("POST", "/api/trash/empty", ids) { res ->
                val sent = (ids["ids"] as? JsonArray)?.mapTo(HashSet()) { (it as JsonPrimitive).content }
                store.write(this) { tx -> purge(tx) { sent == null || it in sent } }
                count(res)
            }
        }
        if (res is Online.Ok) loadTrash()
        res
    }

    // ---------- changes that did not do what was asked ----------

    /** Tasks that did not go to the list they were meant for and that the person was not told about yet, the oldest first. */
    val listsTaken: Flow<List<ListTaken>> = store.meta(Meta.LIST_TAKEN).map(ListTaken::parse).distinctUntilChanged()

    /** The person was told about [told] (what came first of [listsTaken]). */
    suspend fun toldListTaken(told: List<ListTaken>) {
        val mark = sessions.mark() ?: return
        store.write(mark) { tx ->
            val now = ListTaken.parse(tx.meta(Meta.LIST_TAKEN))
            if (now.take(told.size) == told) tx.setMeta(Meta.LIST_TAKEN, ListTaken.format(now.drop(told.size)))
        }
    }

    /**
     * Done tasks whose title or notes contain [query], the newest first, a page of [DONE_PAGE] from [offset]
     * (`searchDone` in store.js: `GET /api/tasks?done=1&q=…`); [list] narrows it to one list. Never from the phone's
     * own copy: that holds the newest hundred only.
     */
    suspend fun searchDone(query: String, list: String? = null, offset: Int = 0): DoneSearch = withContext(io) {
        load()
        val mark = sessions.mark() ?: return@withContext DoneSearch.Failed
        val path = "/api/tasks?done=1&limit=$DONE_PAGE&offset=$offset&q=" + URLEncoder.encode(query, "UTF-8").replace("+", "%20") +
            (list?.let { "&list=" + URLEncoder.encode(it, "UTF-8").replace("+", "%20") } ?: "")
        when (val res = engine.api.call(mark, "GET", path)) {
            // Whether there is more goes by what the server counted, not by what was left of it.
            is ApiResult.Ok -> res.array?.let { DoneSearch.Page(answered(it), more = it.size == DONE_PAGE) } ?: DoneSearch.Failed
            ApiResult.Offline -> DoneSearch.Offline
            else -> DoneSearch.Failed
        }
    }

    // The tasks in an answer that goes to a screen without passing the store, each of them once: a list on the screen cannot hold a task twice.
    private fun answered(array: JsonArray): List<Task> = array.mapNotNull { (it as? JsonObject)?.let(Task::fromJson) }.distinctBy { it.id }

    /**
     * Runs [work] for the login that is there now, for a piece of work of several steps outside the repository (a
     * button of a notification, a batch of uploads): once that login ends the steps that are left do nothing, whoever
     * logs in next.
     */
    suspend fun forLogin(work: suspend () -> Unit) {
        load()
        sessions.work { work() }
    }

    // One request the server has to answer now. Refused or failed: [Online.Refused] with the server's reason.
    // What follows on the answer ([done]) is work of the same login, also when it asks the server something again.
    private val online: OnlineCall = object : OnlineCall {
        override suspend fun invoke(method: String, path: String, body: JsonObject?, done: suspend SessionMark.(ApiResult.Ok) -> Int): Online = work { mark ->
            withContext(io) { ask(mark, method, path, body, done) }
        }

        override suspend fun patient(method: String, path: String, done: suspend SessionMark.(ApiResult.Ok) -> Int): Online = work { mark ->
            withContext(io) { ask(mark, method, path, null, done, AI_TIMEOUT_MS) }
        }

        override suspend fun <T> work(block: suspend (SessionMark) -> T): T {
            load()
            return sessions.work(block)
        }
    }

    private suspend fun ask(mark: SessionMark, method: String, path: String, body: JsonObject?, done: suspend SessionMark.(ApiResult.Ok) -> Int, readTimeoutMs: Int = Api.READ_TIMEOUT_MS): Online {
        if (!mark.live) return Online.Refused(null, null)
        return when (val res = engine.api.call(mark, method, path, body, readTimeoutMs = readTimeoutMs)) {
            is ApiResult.Ok -> Online.Ok(mark.done(res))
            ApiResult.Offline -> Online.Offline
            is ApiResult.Refused -> Online.Refused(res.error).passing(ApiResult.passing(res.status))
            is ApiResult.Failed -> Online.Refused(res.error).passing(true)
            is ApiResult.Unauthorized -> Online.Refused(res.error).passing(true)
        }
    }

    private fun update(t: Task, body: JsonObject) = OutboxOp(type = OpType.UPDATE, taskId = t.id, body = body.toString(), at = clock(), title = t.title)

    // ---------- the Calendar and Tidy up (features `calendar` and `manager`) ----------

    /** The appointments of the linked calendars: the server's last answer, kept on the phone, and fetching it again. */
    val calendars = Calendars(store, io, clock, online, sessions)

    /** What Tidy up needs besides the tasks: its settings and its own changes ("looked at", which lists it skips). */
    val review = ReviewData(store, clock, ::change, online, renew = { engine.sync(Parts(lists = true, config = true), byUser = true) })

    // ---------- sharing (features `share`, `sharedlists` and `celebrate`) ----------

    /** Shared tasks and shared lists: the invitations, the people to pick from, and every change to who shares what. */
    val sharing = Sharing(
        store, io, clock, online,
        edit = { id, fields -> editTask(id, fields) },
        renew = { changedOnly -> engine.sync(if (changedOnly) Parts.NONE else Parts.CHANGED, byUser = true) },
        me = { (accountState.value as? AccountState.LoggedIn)?.userId },
        settings = { engine.sync(Parts(config = true), byUser = true) },
    )

    /** How a tick is celebrated, as set in the web app (`celebration` in `/config.js`: `confetti`, `animals`, `pixel` or `off`); null until the server said. */
    val celebration: Flow<String?> = store.meta(Meta.WEB_CONFIG).map { web -> parse(web)?.text("celebration") }.distinctUntilChanged()

    /**
     * Fetches a file of this Tick's own server into [into] (`GET` [path], with the app's key): a picture of the party
     * of a tick (`/feest/…`), which the web app loads the same way. True when [into] is there and complete; after
     * anything else no file is left behind. Only a path on the server itself, never another address.
     */
    suspend fun fetchFile(path: String, into: File, timeoutMs: Int): Boolean = withContext(io) {
        if (!path.startsWith("/") || path.startsWith("//") || ".." in path) return@withContext false
        val mark = sessions.mark() ?: return@withContext false
        engine.api.download(mark, path, into, connectTimeoutMs = timeoutMs, readTimeoutMs = timeoutMs) is ApiResult.Ok
    }

    // ---------- the lines of a task that are calls of their own (features `places`, `hatrigger`, `condall`) ----------

    /** The favourite places and the address search (public/places.js). */
    val places = SavedPlaces(store, online)

    /** Home Assistant triggers and which a task waits for (public/hatrigger.js). */
    val triggers = Triggers(store, online, told = { tx, id, fields -> engine.told(tx, id, fields) })

    /** "Each separately" or "all at once" per task (public/condall.js). */
    val conditions = Conditions(store, online, renew = { engine.sync(Parts(tasks = true), byUser = true) })

    // ---------- the help of the AI (features `makesmaller`, `aimanager` and `ai`) ----------

    /** Steps for a big task, clearer titles, sorting the old tasks, and what is left of the day's budget: with a connection only. */
    val ai = AiHelp(store, sessions, online, told = engine::told, settled = { mark, id -> settled(mark) { it.taskId == id && (it.type == OpType.CREATE || it.type == OpType.UPDATE) } })

    // ---------- attachments (feature `attachments`) ----------

    /** Photos and files on a task: adding, deleting and fetching them, with a connection only. */
    val attachments = Attachments(store, sessions, engine, io)

    // ---------- the settings of the account (features `timeprefs`, `devices`, and the overdue reminder) ----------

    /**
     * The settings that live on the account and have rows of their own in the app (time zone, default reminder time,
     * day reset, first day of the week, the overdue reminder): reading, changing, and whether this login may.
     * After a change the settings are fetched again, and after another time zone the tasks too (the server moved them).
     */
    val settings = AccountSettings(
        store, io, clock, online, appKey,
        adopted = { engine.loadSettings() },
        renew = { tasks -> engine.sync(if (tasks) Parts.ALL else Parts(config = true), byUser = true) },
        sessions,
    )

    /** The photo behind the lists (feature `background`): fetched, kept and read, never changed. */
    val background = BackgroundPhoto(store, sessions, engine.api, settings, io, clock)

    /** The browsers and phones of the account, for the screen "Devices". */
    val devices = Devices(online)

    // ---------- notifications ----------

    /** The Firebase project this Tick pushes through (`fcm` in `GET /api/config`), or null when its owner set none up. */
    val pushConfig: Flow<PushConfig?> = store.meta(Meta.CONFIG).map { PushConfig.parse(it) }.distinctUntilChanged()

    /**
     * "In 1 hour" in a reminder: moves the reminder to [minutes] from now. The same change as `snooze` in store.js (a
     * plain edit of `remind_at`: the server then counts the reminder as not sent), so it works offline like any edit.
     * [occurrence]: as in [setDone].
     */
    suspend fun snooze(id: String, minutes: Int = 60, occurrence: String? = null) {
        change { tx ->
            tx.task(id)?.takeUnless { movedOn(tx, it, occurrence) }
                ?.let { update(it, buildJsonObject { put("remind_at", IsoTime.format(clock() + minutes * 60_000L)) }) }
        }
    }

    /**
     * Something only the server can do, asked by a button in a notification (`/api/tasks/<id>/tomorrow`,
     * `/api/shares/<id>/accept`, …): `POST` [path] with an empty body. Not queued: without a connection the answer is
     * [ApiResult.Offline] and the caller says so.
     */
    suspend fun post(path: String): ApiResult = withContext(io) {
        load()
        val mark = sessions.mark() ?: return@withContext ApiResult.Unauthorized(ServerError.NONE)
        engine.api.call(mark, "POST", path, JsonObject(emptyMap()))
    }

    /**
     * Tells the server where to push to this phone (`POST /api/push/fcm`): [address] is what Firebase gave, [app] the
     * application id, [locale] the language pushes should come in (`en` or `nl`). What was registered is remembered,
     * so the same call again costs no request; once a day it is said again all the same (the server writes nothing
     * for it), so an address the server lost comes back by itself.
     *
     * The public half of the keys for pushes goes along ([PushKeyring]), so the server can close a push for this phone
     * alone; keys that are not there yet, or got lost, are made here. New keys are something that changed.
     *
     * [INVALID_PUSH] is an answer that stays the same however often it is asked: that is remembered too, and asked
     * again only when something changed, or the next day.
     */
    suspend fun registerPush(address: PushAddress, app: String, locale: String?): ApiResult = withContext(io) {
        load()
        val session = sessions.mark() ?: return@withContext ApiResult.Unauthorized(ServerError.NONE)
        // None: the login ended just now, or this phone cannot make keys. Without them nothing is registered.
        val keys = pushKeys.ofOrNew(session) ?: return@withContext if (session.live) ApiResult.Failed(0, ServerError.NONE) else ApiResult.Unauthorized(ServerError.NONE)
        val p256dh = PushCrypto.encode(keys.publicKey)
        val day = IsoTime.format(clock()).take(10)
        val mark = listOf(address.value, address.kind, app, locale.orEmpty(), day, p256dh).joinToString("\n")
        val (known, refused) = store.read { it.meta(Meta.PUSH) to it.meta(Meta.PUSH_REFUSED) }
        if (known == mark) return@withContext ApiResult.Ok(200, "{}")
        if (refused == mark) return@withContext ApiResult.Refused(400, ServerError(INVALID_PUSH))
        val body = buildJsonObject {
            put("token", address.value)
            put("kind", address.kind)
            put("app", app)
            if (locale != null) put("locale", locale)
            put("p256dh", p256dh)
            put("auth", PushCrypto.encode(keys.auth))
        }
        val res = engine.api.call(session, "POST", "/api/push/fcm", body)
        if (res is ApiResult.Ok) store.write(session) { it.setMeta(Meta.PUSH, mark) }
        if (res is ApiResult.Refused && res.error.key == INVALID_PUSH) store.write(session) { it.setMeta(Meta.PUSH_REFUSED, mark) }
        res
    }

    /**
     * Takes this phone's push address off the server, when one was registered (the server stopped offering push). The
     * keys for pushes go with it.
     */
    suspend fun unregisterPush() = withContext(io) {
        load()
        val mark = sessions.mark()
        val token = pushToken()
        if (mark != null && token != null) {
            val res = engine.api.call(mark, "DELETE", "/api/push/fcm", buildJsonObject { put("token", token) })
            // Said by the server, so also when nobody waits for it any more: otherwise the phone goes on thinking it is registered.
            if (res is ApiResult.Ok || res is ApiResult.Refused) withContext(NonCancellable) {
                store.write(mark) { it.setMeta(Meta.PUSH, null) }
                pushKeys.drop(mark)
            }
        } else if (mark != null) pushKeys.drop(mark)
        Unit
    }

    /** The push address the server knows of this phone, or null. A store that does not open does not hold up a logout. */
    private suspend fun pushToken(): String? = try {
        store.read { it.meta(Meta.PUSH) }?.substringBefore('\n')?.takeIf { it.isNotEmpty() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    // A subtask of a repeating task: the occurrence of the parent goes along. When the tick arrives after the parent
    // was ticked elsewhere, the server does not apply it to the next occurrence.
    private fun JsonObjectBuilder.occurrenceOfParent(tx: StoreTx, t: Task) {
        t.parentId?.let(tx::task)?.repeat?.let { put("occurrence", it.at) }
    }

    // [occurrence] is a time of this repeating task (of the parent, for a subtask) that has passed: it is on another one now.
    private fun movedOn(tx: StoreTx, t: Task, occurrence: String?): Boolean {
        val now = (if (t.parentId == null) t else tx.task(t.parentId))?.repeat?.at
        return occurrence != null && now != null && IsoTime.ms(occurrence) != IsoTime.ms(now)
    }

    // On someone else's name (the task or its parent): only that person ticks or reopens it (the server refuses others).
    private fun claimedByOther(tx: StoreTx, t: Task): Boolean {
        val by = t.json.child("claimed_by") ?: t.parentId?.let(tx::task)?.json?.child("claimed_by") ?: return false
        return by.text("id") != (accountState.value as? AccountState.LoggedIn)?.userId
    }

    /** Applies a change on the phone, queues it and starts sending it. Null when [build] found nothing to do. */
    private suspend fun change(build: (StoreTx) -> OutboxOp?): OutboxOp? = change(build) { _, _, _, _ -> }

    /** As [change], with what belongs to it in the same step ([SyncEngine.change]). */
    private suspend fun change(build: (StoreTx) -> OutboxOp?, also: (StoreTx, SessionMark, OutboxOp, add: (OutboxOp?) -> Unit) -> Unit): OutboxOp? {
        load()
        val mark = sessions.mark() ?: return null
        var known: List<String> = emptyList()
        val op = engine.change(mark, { tx ->
            known = tx.lists().map { it.name }
            build(tx)
        }) { tx, first, add -> also(tx, mark, first, add) } ?: return null
        send(SyncEngine.partsFor(op, known))
        return op
    }

    /** Another screen of the app is on show: a reason to try again what could not be sent ([SyncEngine.retry]). */
    fun screenOpened() {
        scope.launch { engine.retry(soon = true) }
    }

    private fun send(parts: Parts) {
        scope.launch {
            val sent = sending()
            try {
                engine.sync(parts, soon = true)
            } finally {
                sent()
            }
        }
    }

    companion object {
        /** The server's word for "only the key of the app itself may do this" (`src/weblogin.ts`). */
        const val APP_KEY_ONLY = "err.app_key_only"

        /** The server's word for a push address (or the keys with it) it cannot use (`src/index.ts`). */
        const val INVALID_PUSH = "err.invalid_fcm_token"

        /** Logging out: so long (ms) what waits gets to be sent first, … */
        const val SEND_FIRST_MS = 3_000L

        /** … and so long the server gets to end the key. */
        const val END_KEY_MS = 3_000L

        /** The AI may think this long: the server asks it a second time when the first answer is no good. */
        const val AI_TIMEOUT_MS = 90_000

        /** The room between two positions (as the server and store.js). */
        const val STEP = 1_000_000.0

        /** [Online.Refused.key] when nothing was asked, because a change of this phone has to reach the server first and does not yet. */
        const val CHANGE_WAITS = "nat.change_waits"

        /** The done tasks of one list are fetched this many at a time (the most the server gives). */
        const val CLEAR_PAGE = 500

        /** How many deleted tasks the trash shows (as the web app). */
        const val TRASH_LIMIT = 200

        /** A page of done tasks in a search (`HIT_PAGE` in store.js): a full page means there may be more. */
        const val DONE_PAGE = 50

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
