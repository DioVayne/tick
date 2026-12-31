package nl.detussenpartij.tick.core.data

import android.app.Application
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.PrefsAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.news.NewsSeenSync
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.UrlConnectionTransport
import nl.detussenpartij.tick.core.notify.AndroidNoticeBoard
import nl.detussenpartij.tick.core.notify.AndroidReminderAlarm
import nl.detussenpartij.tick.core.notify.NoticeBackend
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.notify.PrefsReminderLedger
import nl.detussenpartij.tick.core.notify.PrefsPushKeyStore
import nl.detussenpartij.tick.core.notify.PushInbox
import nl.detussenpartij.tick.core.notify.PushKeyring
import nl.detussenpartij.tick.core.notify.PushRegistrar
import nl.detussenpartij.tick.core.notify.Reminders
import nl.detussenpartij.tick.core.notify.asReminderTask
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.room.RoomStore
import nl.detussenpartij.tick.core.store.room.TickDatabase
import nl.detussenpartij.tick.core.settings.AccountNews
import nl.detussenpartij.tick.core.sync.Aftermath
import nl.detussenpartij.tick.core.sync.LogicRepeatEngine
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.RepeatEngine
import nl.detussenpartij.tick.core.sync.SendWhileOpen
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.sync.SyncJobs
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncTriggers
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.takeover.BrowserNotes
import nl.detussenpartij.tick.core.takeover.Farewells
import nl.detussenpartij.tick.core.takeover.TakeOver
import nl.detussenpartij.tick.core.takeover.WayBack
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import nl.detussenpartij.tick.core.web.WebHost
import nl.detussenpartij.tick.logic.ReminderTask
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * The data layer of the app in one place: `TickCore.get(context).repository` is what screens use.
 *
 * Made on first use and kept for the life of the process. Making it reads no file and opens no connection, so it may
 * happen anywhere; the login is read and the database is opened later, on a background thread ([start], or the first
 * time a screen collects a flow). Nothing here ever waits on the main thread.
 */
class TickCore private constructor(context: Context, setup: Setup) {
    private val app = context.applicationContext

    /** Work that outlives a screen (sending a change, a sync round). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // The round that is asked for in a moment, while it is waited for.
    private val soonAgain = AtomicReference<Job?>()

    private val accounts = PrefsAccountStore(app, setup.defaultBase)
    private val sessions = Sessions(accounts)

    /** Only in the build that comes in the place of the app before it (docs/switch-over.md): what that one kept. */
    private val takeOver = if (setup.takesOver) TakeOver(app, account = { accounts.load() }, clean = { pushKeys.clear(); cleaned(it.mayReturn, it.taken) }) else null

    // The takeover is part of opening the database: whatever reads a task first in this process waits for it.
    private val store = RoomStore { TickDatabase.open(app).also { db -> takeOver?.into(RoomStore { db }) } }
    private val api = Api(UrlConnectionTransport())
    private val pushKeys = PushKeyring(PrefsPushKeyStore(app))

    /** The sync itself; screens use [repository], background jobs use this. */
    val engine = SyncEngine(api, sessions, store).also { engine ->
        engine.repeatEngine = setup.repeatEngine
        engine.onWaiting = { SyncJobs.scheduleFlush(app) }
    }

    private val login = Login(api, Login.deviceName(Build.MODEL, setup.deviceSuffix))

    val repository: TickRepository = TickRepository(
        sessions = sessions,
        store = store,
        engine = engine,
        login = login,
        scope = scope,
        onAccount = { loggedIn -> if (loggedIn) SyncJobs.schedulePeriodic(app) else SyncJobs.cancel(app) },
        onWiped = { mayReturn -> cleaned(mayReturn, taken = false) },
        onRenewed = {
            // A page session belongs to the key it was made with.
            WebHost.wipe(app)
            SyncHooks.runKeyReplaced(app)
        },
        onEntered = { SyncHooks.runLoggedIn(app) },
        besides = { repo -> KeepsUnsent.all(setup.keeps(), app, repo) },
        sending = { Aftermath.sending(app)::end },
        carryOut = { repo -> AfterCreates.rest(app, repo, setup.afterCreates()) },
        soon = { ms ->
            // One at a time: the last one that was asked for looks at everything that waits.
            soonAgain.getAndSet(scope.launch {
                delay(ms)
                soonAgain.set(null)
                engine.sync(Parts.TASKS)
            })?.cancel()
        },
        pushKeys = pushKeys,
    )

    /**
     * What is kept of an account outside the database goes: the one place, for a logout, another login and the takeover.
     * The page host of `core/web` first (its cookie and storage belong to the account), then what features added.
     */
    private fun cleaned(mayReturn: Boolean, taken: Boolean) {
        WebHost.wipe(app)
        reminders.wiped(mayReturn, taken)
        SyncHooks.runAccountWiped(app, mayReturn, taken)
    }

    /** "What's new" seen, on the account too: the dot is gone on every device once the news was read on one. */
    private val news = AccountNews(repository.settings, sessions, scope)

    init {
        NewsSeenSync.account = news
        // After every round: first what sharing keeps on the phone (the invitations), then the work of the features.
        engine.onRound = { round ->
            try {
                repository.sharing.afterRound(round)
                if (round.result == SyncResult.Ok) news.retry()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // the invitations wait for the next round
            }
            SyncHooks.runAfterSync(app, round)
            // Last: it is a round of its own for what was chosen for new tasks and is not on the server yet.
            if (round.result == SyncResult.Ok) AfterCreates.afterRound(app, repository, setup.afterCreates, scope)
        }
    }

    /** The application: for features that need a context outside a screen (background work). */
    val context: Context get() = app

    private val lastSync = store.meta(Meta.LAST_SYNC).map { it?.toLongOrNull() }.distinctUntilChanged()

    // A light round: send what waits and fetch the open tasks.
    private suspend fun fetchTasks(): Boolean = engine.sync(Parts.TASKS) is SyncResult.Ok

    /**
     * Reminders on the phone itself and what a push of the server shows (`core.notify`): one alarm for the next
     * reminder, the notifications and their buttons. It runs in every start of the process (also one for an alarm or
     * a push), as long as the reminders feature registered its texts ([Notices.texts]).
     */
    val reminders: Reminders = Reminders(
        openTasks = repository.openTasks,
        lastSync = lastSync,
        session = {
            repository.load()
            sessions.current()
        },
        lookup = repository::task,
        sync = ::fetchTasks,
        firstSync = { store.read { it.meta(Meta.FIRST_SYNC) }?.toLongOrNull() },
        board = AndroidNoticeBoard(app),
        ledger = PrefsReminderLedger(app),
        alarm = AndroidReminderAlarm(app),
        backend = object : NoticeBackend {
            override suspend fun task(taskId: String): ReminderTask? = repository.task(taskId)?.asReminderTask()
            override suspend fun refresh(): Boolean = fetchTasks()
            override suspend fun done(taskId: String, occurrence: String?) {
                repository.setDone(taskId, occurrence)
            }
            override suspend fun snooze(taskId: String, minutes: Int, occurrence: String?) = repository.snooze(taskId, minutes, occurrence)
            override suspend fun post(path: String): ApiResult = repository.post(path)
        },
        strings = { id, arg -> if (arg == null) app.getString(id) else app.getString(id, arg) },
        scope = scope,
        before = { takeOver?.since() ?: 0 },
    )

    /**
     * Push from the server (Firebase Cloud Messaging): keeps the server informed of this phone's address. Dormant
     * until the push feature gives it a Firebase (`attach`/`start`) and the server offers push; see [PushRegistrar].
     */
    val push: PushRegistrar = PushRegistrar(
        account = repository.account,
        config = repository.pushConfig,
        tick = lastSync,
        register = repository::registerPush,
        unregister = { repository.unregisterPush() },
        appPackage = app.packageName,
        // The app has English and Dutch texts; pushes come in the one the phone shows.
        locale = { if (Locale.getDefault().language == "nl") "nl" else "en" },
        scope = scope,
        session = repository::forLogin,
    )

    /** Where a push comes in, still closed: opens it and hands it to [reminders]. Also in a start without a screen. */
    val inbox: PushInbox = PushInbox(
        session = {
            repository.load()
            sessions.mark()
        },
        keys = pushKeys,
        show = reminders::onPush,
        sync = ::fetchTasks,
        register = push::again,
    )

    /** What the browser still says for the app before this one; null in an app that did not come in its place. */
    val browserNotes: BrowserNotes? = takeOver?.let { before ->
        BrowserNotes(
            ledger = PrefsReminderLedger(app),
            task = { repository.task(it)?.asReminderTask() },
            sync = ::fetchTasks,
            ring = { reminders.replan() },
            pushes = { store.read { it.meta(Meta.PUSH) } != null },
            since = before::since,
            session = {
                repository.load()
                sessions.current()
            },
            owner = accounts::browserOwner,
            byTrigger = { task, show -> reminders.byTrigger(task, show) },
        )
    }

    private val started = AtomicBoolean()

    /**
     * Starts the data layer when the app starts: reads the login, and from then on syncs when the app comes to the
     * front (the first screen included), when the network comes back and every 15 minutes in the background. Returns at
     * once. Call it from `Application.onCreate`, before the first screen; more than once is safe.
     */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        reminders.start()
        // Android ended the process before a change was sent, and a job brought the app back for it.
        Aftermath.resume += {
            runBlocking {
                engine.sendWaiting()
                // What was chosen for a new task follows a round that went well.
                if (repository.later.all().isNotEmpty()) engine.sync(Parts.TASKS)
            }
        }
        repository.drafts.start(app as? Application)
        scope.launch { repository.load() }
        takeOver?.let { before -> afterTakeOver(before) }
        // Not needed for the first screen, but on the main thread as soon as a page of the Tick opens.
        scope.launch { WebHost.ahead(app) }
        // Before the triggers: the round of the first screen should know that the app is open.
        (app as? Application)?.let { SendWhileOpen(it, engine, scope).start() }
        (app as? Application)?.let { SyncTriggers(it, engine, scope, ready = repository::load).start() }
    }

    /** What goes on after a takeover: logouts the app before this one did not finish, and the way back to it. */
    private fun afterTakeOver(before: TakeOver) {
        val farewells = Farewells(app, login)
        val finish = {
            if (farewells.waits()) {
                val sending = Aftermath.sending(app)
                try {
                    // Job 102 waits for a network, and the app that starts for it comes here again.
                    if (!farewells.run()) SyncJobs.scheduleFlush(app)
                } finally {
                    sending.end()
                }
            }
        }
        // After the login was read: that takes the jobs away when nobody is logged in.
        scope.launch {
            repository.load()
            finish()
        }
        val back = WayBack(app, store, sessions) { before.settled }
        back.start(scope)
        SyncHooks.afterPeriodic += {
            back.leave(list = true)
            finish()
        }
    }

    /**
     * What the app tells the data layer about itself, before the first [get].
     *
     * @property defaultBase the address this build starts on (the app's `TICK_BASE`), or empty: the user types one.
     * @property deviceSuffix what comes after the phone's model in the name of the key, as shown under Devices.
     * @property repeatEngine the repeat rules: `:logic`'s port of public/repeat.js. Null switches them off on the phone (a
     *   ticked repeating task then waits for the server to move on).
     * @property keeps the features that keep something on the phone that the server does not have: what a login of
     *   somebody else asks about first, besides the changes in the outbox.
     * @property afterCreates what features do with a new task once the server has it, for what waits from an earlier run
     *   of the app: every feature that can, also one that is switched off by now.
     * @property takesOver this build is installed in the place of the app before it and takes over what that one kept
     *   (`-PtickSwitch=on`, docs/switch-over.md). Never in an app that lives next to it.
     */
    data class Setup(
        val defaultBase: String = "",
        val deviceSuffix: String = " (Tick Next)",
        val repeatEngine: RepeatEngine? = LogicRepeatEngine,
        val keeps: () -> List<KeepsUnsent> = { emptyList() },
        val afterCreates: () -> List<AfterCreate> = { emptyList() },
        val takesOver: Boolean = false,
    )

    companion object {
        /** Set once in `Application.onCreate`, before anything asks for the core. */
        @Volatile var setup: Setup = Setup()

        @Volatile private var instance: TickCore? = null

        fun get(context: Context): TickCore = instance ?: synchronized(this) {
            instance ?: TickCore(context, setup).also { instance = it }
        }

        /** The core when it was made already, or null: for code that has no context at hand (a feature's `start`). */
        fun peek(): TickCore? = instance
    }
}
