package nl.detussenpartij.tick.core.account

import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext

/**
 * The mark of one login in this run of the app: whose data the phone holds, from the moment somebody logged in until
 * that login ends. Made by [Sessions] alone, taken **once, at the start** of every piece of work, and looked at again
 * where it matters: the store writes only for a mark that is [live] (looked at inside the transaction), the Api sends
 * only for one (looked at right before the request, and again before the answer is given back), and what is kept in
 * memory or in the preferences goes through [ifLive] or a [SessionValue].
 *
 * So work that began for somebody who has gone meanwhile stops by itself, wherever it was. The same person logging in
 * again keeps the mark: only the key in it is another one, and late work goes on with the new key.
 *
 * As an element of a coroutine (`withContext(mark)`) or of a thread ([runOn]) the mark is **pinned**: everything in
 * there that asks for a mark gets this one, also when somebody else has logged in by then.
 */
class SessionMark internal constructor(account: Account?, private val lock: Any) : ThreadContextElement<SessionMark?> {
    @Volatile private var known: Account? = account

    /** Is this still who is logged in? */
    @Volatile var live = account != null
        private set

    /** The server ended this login, nobody chose to: what the person was busy with waits for the same person. */
    @Volatile private var mayReturn = false

    /** The address and the newest key of this login; null when it is not [live]. */
    val account: Account? get() = known.takeIf { live }

    /** Whose it is ([Owner]), also when it is over; empty for [NOBODY]. */
    val owner: String get() = known?.let(Owner::of).orEmpty()

    /** The person's id on their Tick, also when the login is over; empty when it is not known. */
    val userId: String get() = known?.userId.orEmpty()

    /**
     * Runs [block] when this login is still there, and keeps it from ending meanwhile: for what is kept in memory or
     * in the preferences, or shown in the notification bar. Short work only, nothing that waits. False: it was over,
     * and nothing happened.
     */
    fun ifLive(block: Runnable): Boolean = synchronized(lock) {
        val here = live
        if (here) block.run()
        here
    }

    /** Somebody logged in after this login: what waited for its person is gone, or theirs again under the new one. */
    private var followed = false

    /**
     * As [ifLive], and also after the server ended this login as long as nobody logged in since: for what the person
     * typed or spoke here, which waits for them on this phone (a draft). Whoever logs in next gets a phone without it,
     * unless it is the same person.
     */
    fun ifWaiting(block: Runnable): Boolean = synchronized(lock) {
        val here = live || (mayReturn && !followed)
        if (here) block.run()
        here
    }

    /** May something of this login be kept in memory for later: it is still there, or the same person may come back. */
    val keeps: Boolean get() = live || mayReturn

    /** May what was kept under [other] be shown under this login? The same login, or the same person after the server ended it. */
    fun continues(other: SessionMark): Boolean = this === other || (other.mayReturn && userId.isNotEmpty() && owner == other.owner)

    internal fun end(mayReturn: Boolean) {
        this.mayReturn = mayReturn
        live = false
    }

    internal fun follow() {
        followed = true
    }

    internal fun become(account: Account) {
        known = account
    }

    /** Never the key: this may end up in a log. */
    override fun toString(): String = "SessionMark(${if (live) "live" else "over"})"

    // ---------- pinned to a coroutine or a thread ----------

    override val key: CoroutineContext.Key<*> get() = Key

    override fun updateThreadContext(context: CoroutineContext): SessionMark? = here.get().also { here.set(this) }

    override fun restoreThreadContext(context: CoroutineContext, oldState: SessionMark?) = here.set(oldState)

    companion object Key : CoroutineContext.Key<SessionMark> {
        private val here = ThreadLocal<SessionMark?>()

        /** For work that starts while nobody is logged in: it never does anything for somebody who logs in later. */
        @JvmField val NOBODY = SessionMark(null, Any())

        /** The mark this thread works for, or null when it is not pinned. */
        @JvmStatic fun pinned(): SessionMark? = here.get()

        /** Runs [work] on this thread, pinned to [mark] ([NOBODY] for null). */
        @JvmStatic
        fun runOn(mark: SessionMark?, work: Runnable) {
            val before = here.get()
            here.set(mark ?: NOBODY)
            try {
                work.run()
            } finally {
                here.set(before)
            }
        }

        /**
         * For what belongs to the account and is kept in the preferences: runs [write], unless this thread works for
         * a login that is over. A thread that is not pinned (a tap on a screen) writes for whoever is there.
         */
        @JvmStatic
        fun guarded(write: Runnable): Boolean {
            val mark = here.get()
            if (mark != null) return mark.ifLive(write)
            write.run()
            return true
        }

        /** As [guarded], for what may wait for the same person: see [ifWaiting]. */
        @JvmStatic
        fun guardedWaiting(write: Runnable): Boolean {
            val mark = here.get()
            if (mark != null) return mark.ifWaiting(write)
            write.run()
            return true
        }
    }
}

/**
 * The one place that knows who is logged in ([AccountStore] is only where that is kept). A login begins and ends here
 * in one step: the address, the key, whose it is and the [SessionMark] change together, so no work can start with the
 * key of one person and the mark of another. Between two logins nobody is there, and nothing starts.
 *
 * [current] reads the stored login the first time: use it on a background thread, [peek] anywhere.
 */
class Sessions(private val accounts: AccountStore) {
    private val lock = Any()

    @Volatile private var mark: SessionMark? = null

    // The login that ended last, until somebody logs in.
    private var last: SessionMark? = null

    @Volatile private var loaded = false

    private val clears = CopyOnWriteArrayList<() -> Unit>()

    /** Who is there now; null when nobody is logged in, and while a login is ending. */
    fun current(): SessionMark? = known()?.takeIf { it.live }

    /** As [current] without reading anything: null too in the first moments after the app started. */
    fun peek(): SessionMark? = mark?.takeIf { it.live }

    private fun known(): SessionMark? {
        if (loaded) return mark
        return synchronized(lock) {
            if (!loaded) {
                mark = accounts.load()?.let { SessionMark(it, lock) }
                loaded = true
            }
            mark
        }
    }

    /** The mark for the work that starts here: the one it is pinned to, or who is there now. Null: there is nothing to do. */
    suspend fun mark(): SessionMark? {
        val pinned = currentCoroutineContext()[SessionMark] ?: SessionMark.pinned()
        return if (pinned != null) pinned.takeIf { it.live } else current()
    }

    /** The login to go on with for somebody who began under [mark]: the one now when it is of the same person, else [mark] itself. */
    fun again(mark: SessionMark): SessionMark = current()?.takeIf { it.continues(mark) } ?: mark

    /** One piece of work for one login: [block] gets the mark and is pinned to it ([SessionMark.NOBODY] when nobody is there). */
    suspend fun <T> work(block: suspend (SessionMark) -> T): T {
        val mark = mark() ?: SessionMark.NOBODY
        return withContext(mark) { block(mark) }
    }

    /** [clear] empties something that belongs to one login: done in the same step in which a login ends. In memory only, and short. */
    fun onEnd(clear: () -> Unit) {
        clears += clear
    }

    /** Somebody logged in, on a phone that holds nothing of anybody else any more. */
    internal fun begin(account: Account): SessionMark = synchronized(lock) {
        check(known() == null) { "a login ends before the next one begins" }
        last?.follow()
        last = null
        accounts.endBrowser()
        accounts.save(account)
        SessionMark(account, lock).also { mark = it }
    }

    /** The same person has a new key, or the server said whose key it is: the login goes on. False: it was over. */
    internal fun renew(mark: SessionMark, account: Account): Boolean = mark.ifLive {
        accounts.save(account)
        mark.become(account)
    }

    /** The login is over; what was stored of it stays until [forget]. */
    internal fun end(mayReturn: Boolean) = synchronized(lock) {
        known()?.let {
            it.end(mayReturn)
            last = it
        }
        mark = null
        // Here and not only in [forget]: an app that is ended in between must not find it again.
        accounts.endBrowser()
        clears.forEach { it() }
    }

    /** The address used last, also when logged out. */
    fun base(): String = accounts.base()

    /** Remembers [base] for a login to come. */
    internal fun setBase(base: String) = accounts.setBase(base)

    /** The stored key goes too; the address stays. */
    internal fun forget() = synchronized(lock) { accounts.clearLogin() }
}

/** One at a time per login: who logs in does not wait for the last request of the login before. */
class SessionLock {
    private var held: Pair<SessionMark, Mutex>? = null

    suspend fun <T> withLock(mark: SessionMark, block: suspend () -> T): T {
        val mutex = synchronized(this) { held?.takeIf { it.first === mark }?.second ?: Mutex().also { held = mark to it } }
        return mutex.withLock { block() }
    }
}

/** Something kept in memory about one login: [empty] again in the same step in which that login ends, and work for a login that is over cannot fill it. */
class SessionValue<T>(sessions: Sessions, private val empty: T) {
    private val state = MutableStateFlow(empty)

    val flow: StateFlow<T> = state

    val value: T get() = state.value

    init {
        sessions.onEnd { state.value = empty }
    }

    /** False: the login of [mark] is over and nothing was kept. */
    fun set(mark: SessionMark, value: T): Boolean = mark.ifLive { state.value = value }

    fun update(mark: SessionMark, change: (T) -> T): Boolean = mark.ifLive { state.value = change(state.value) }
}
