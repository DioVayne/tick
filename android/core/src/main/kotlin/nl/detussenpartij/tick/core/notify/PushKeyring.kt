package nl.detussenpartij.tick.core.notify

import android.content.Context
import android.content.SharedPreferences
import nl.detussenpartij.tick.core.account.SessionMark

/** Where the keys for pushes live on the phone. Every method reads or writes storage: call from a background thread. */
interface PushKeyStore {
    /** The keys that were made for [owner] (`<address>|<user id>`); null when there are none, or they are of somebody else or broken. */
    fun load(owner: String): PushKeys?

    fun save(owner: String, keys: PushKeys)

    /** The keys go; [renewedAt] stays. */
    fun drop()

    /** When the keys were made anew because a push did not open (ms), or null. */
    var renewedAt: Long?

    /** Everything goes. */
    fun clear()
}

/**
 * [PushKeyStore] in a preferences file of its own, in the app's private storage. Like everything of Tick it goes into
 * no backup and not to a new phone (`allowBackup` and `data_extraction_rules.xml` of the app).
 */
class PrefsPushKeyStore(context: Context) : PushKeyStore {
    private val app = context.applicationContext

    // Opened on first use (a background thread), not when the app starts.
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override fun load(owner: String): PushKeys? {
        if (prefs.getString(OWNER, null) != owner) return null
        fun bytes(name: String, size: Int) = prefs.getString(name, null)?.let(PushCrypto::decode)?.takeIf { it.size == size }
        return PushKeys(
            secret = bytes(SECRET, PushCrypto.PRIVATE_KEY) ?: return null,
            publicKey = bytes(PUBLIC, PushCrypto.PUBLIC_KEY) ?: return null,
            auth = bytes(AUTH, PushCrypto.AUTH) ?: return null,
        )
    }

    // commit: the server hears of these keys next, so they have to be there when the app is ended right after that.
    override fun save(owner: String, keys: PushKeys) {
        prefs.edit().putString(OWNER, owner)
            .putString(SECRET, PushCrypto.encode(keys.secret))
            .putString(PUBLIC, PushCrypto.encode(keys.publicKey))
            .putString(AUTH, PushCrypto.encode(keys.auth))
            .commit()
    }

    override fun drop() {
        if (prefs.contains(OWNER)) prefs.edit().remove(OWNER).remove(SECRET).remove(PUBLIC).remove(AUTH).commit()
    }

    override var renewedAt: Long?
        get() = if (prefs.contains(RENEWED)) prefs.getLong(RENEWED, 0) else null
        set(value) {
            prefs.edit().apply { if (value == null) remove(RENEWED) else putLong(RENEWED, value) }.commit()
        }

    override fun clear() {
        if (prefs.all.isNotEmpty()) prefs.edit().clear().commit()
    }

    companion object {
        const val FILE = "tick_push_keys"
        private const val OWNER = "owner"
        private const val SECRET = "secret"
        private const val PUBLIC = "public"
        private const val AUTH = "auth"
        private const val RENEWED = "renewedAt"
    }
}

/** [PushKeyStore] in memory: for tests. */
class MemoryPushKeyStore : PushKeyStore {
    var held: Pair<String, PushKeys>? = null

    override var renewedAt: Long? = null

    override fun load(owner: String): PushKeys? = held?.takeIf { it.first == owner }?.second

    override fun save(owner: String, keys: PushKeys) {
        held = owner to keys
    }

    override fun drop() {
        held = null
    }

    override fun clear() {
        held = null
        renewedAt = null
    }
}

/**
 * The keys this phone opens pushes with, one pair per login. Made when push is first registered
 * ([nl.detussenpartij.tick.core.data.TickRepository.registerPush]) and gone when the login ends, however it ends, or
 * when the server stops offering push: a push that still comes for somebody who left cannot be opened any more.
 *
 * Everything is done for the login of a [SessionMark]: keys of somebody else are never given, and work for a login that
 * is over makes and removes nothing.
 */
class PushKeyring(private val store: PushKeyStore, private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Any()

    /** The keys of this login, made now when there are none; null when the login is over or the phone cannot make any. */
    fun ofOrNew(mark: SessionMark): PushKeys? = synchronized(lock) {
        var keys: PushKeys? = null
        val here = mark.ifLive { keys = store.load(mark.owner) }
        if (!here) null else keys ?: make(mark)
    }

    /** The text of a push for this login, or null when it does not open. */
    fun open(mark: SessionMark, sealed: String): String? {
        val keys = synchronized(lock) { if (mark.live) store.load(mark.owner) else null } ?: return null
        return PushCrypto.open(sealed, keys)
    }

    /**
     * A push did not open, so the server closes them for keys this phone does not have (any more): makes new ones, which
     * the next registration tells the server. False: nothing happened. At most once per [RENEW_MS], also over starts of
     * the app: somebody who sends rubbish cannot keep the phone busy, and pushes that were under way when the keys
     * changed do not change them again.
     */
    fun renew(mark: SessionMark): Boolean = synchronized(lock) {
        val now = clock()
        val last = store.renewedAt
        // A time in the future: the clock was set back since.
        if (last != null && now - last in 0 until RENEW_MS) return false
        if (make(mark) == null) return false
        mark.ifLive { store.renewedAt = now }
    }

    private fun make(mark: SessionMark): PushKeys? {
        val keys = PushCrypto.newKeys() ?: return null
        return keys.takeIf { mark.ifLive { store.save(mark.owner, keys) } }
    }

    /** The server does not push to this login any more. */
    fun drop(mark: SessionMark) = synchronized(lock) {
        mark.ifLive { store.drop() }
        Unit
    }

    /** The login is over: nothing of it stays. Called before somebody else can log in. */
    fun clear() = synchronized(lock) { store.clear() }

    companion object {
        /** As long as the longest any push of the server waits for a phone (Home Assistant: 6 hours). */
        const val RENEW_MS = 6 * 60 * 60_000L
    }
}
