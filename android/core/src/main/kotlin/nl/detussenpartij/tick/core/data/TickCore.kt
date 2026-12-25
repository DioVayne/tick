package nl.detussenpartij.tick.core.data

import android.app.Application
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.PrefsAccountStore
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.UrlConnectionTransport
import nl.detussenpartij.tick.core.store.room.RoomStore
import nl.detussenpartij.tick.core.store.room.TickDatabase
import nl.detussenpartij.tick.core.sync.RepeatEngine
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.sync.SyncJobs
import nl.detussenpartij.tick.core.sync.SyncTriggers
import java.util.concurrent.atomic.AtomicBoolean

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

    private val accounts = PrefsAccountStore(app, setup.defaultBase)
    private val store = RoomStore { TickDatabase.open(app) }
    private val api = Api(UrlConnectionTransport())

    /** The sync itself; screens use [repository], background jobs use this. */
    val engine = SyncEngine(api, accounts, store).also { engine ->
        engine.repeatEngine = setup.repeatEngine
        engine.onWaiting = { SyncJobs.scheduleFlush(app) }
        engine.onRound = { round -> SyncHooks.runAfterSync(app, round) }
    }

    val repository = TickRepository(
        accounts = accounts,
        store = store,
        engine = engine,
        login = Login(api, Login.deviceName(Build.MODEL, setup.deviceSuffix)),
        scope = scope,
        onAccount = { loggedIn -> if (loggedIn) SyncJobs.schedulePeriodic(app) else SyncJobs.cancel(app) },
        onWiped = { SyncHooks.runAccountWiped(app) },
    )

    /** The application: for features that need a context outside a screen (background work). */
    val context: Context get() = app

    private val started = AtomicBoolean()

    /**
     * Starts the data layer when the app starts: reads the login, syncs once, and from then on syncs when the app
     * comes to the front, when the network comes back and every 15 minutes in the background. Returns at once; safe to
     * call from `Application.onCreate` and more than once.
     */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            repository.load()
            (app as? Application)?.let { SyncTriggers(it, engine, scope).start() }
        }
    }

    /**
     * What the app tells the data layer about itself, before the first [get].
     *
     * @property defaultBase the address this build is fixed on (the app's `TICK_BASE`), or empty: the user types one.
     * @property deviceSuffix what comes after the phone's model in the name of the key, as shown under Devices.
     * @property repeatEngine the port of the repeat rules, once `:logic` has it.
     */
    data class Setup(
        val defaultBase: String = "",
        val deviceSuffix: String = " (Tick Next)",
        val repeatEngine: RepeatEngine? = null,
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
