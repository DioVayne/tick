package nl.detussenpartij.tick.core.account

import android.content.Context
import android.content.SharedPreferences
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/**
 * The Tick this phone is logged in to: its address, the API key and whose key it is.
 *
 * @property base `https://host[:port]`, no trailing slash.
 * @property token the API key (`tick_…`), sent as `Authorization: Bearer`.
 * @property userId the account's id on that Tick; empty for a key from before the server said whose it was.
 * @property kind what kind of key the server said it gave at login: [KIND_APP] for the key of the app itself, which may
 *   also open the Tick's own pages inside the app (`core/web`); empty for every other key (a login from before that
 *   existed, a server that does not know it, a key that was pasted).
 */
data class Account(val base: String, val token: String, val userId: String, val kind: String = "") {
    /** May this login open a page of the Tick inside the app? Otherwise the page asks to log in again. */
    val opensWebPages: Boolean get() = kind == KIND_APP

    /** Never the key itself: this may end up in a log or a crash report. */
    override fun toString(): String = "Account(base=$base, userId=$userId, token=***)"

    companion object {
        /** The kind of the key the app itself holds (`kind` in the answer of `POST /api/pair/redeem`). */
        const val KIND_APP = "app"
    }
}

/**
 * Whose data the phone holds, as one text: `<address>|<user id>` ([nl.detussenpartij.tick.core.store.Meta.OWNER]). The
 * address counts as an address, not as it was typed. Without a user id (a login from before the server said it) it is
 * not known who it is, only where.
 */
object Owner {
    enum class Whose {
        /** The same Tick and the same, known, person. */
        SAME,

        /** Another person, or another Tick. */
        OTHER,

        /** The same Tick, but the phone was never told whose the data is. */
        UNKNOWN,
    }

    fun of(base: String, userId: String): String = "${TickAddress.normalize(base) ?: base}|$userId"

    fun of(account: Account): String = of(account.base, account.userId)

    /** The same text with the address in the one way of writing. */
    fun normal(owner: String): String = of(owner.substringBeforeLast('|'), owner.substringAfterLast('|', ""))

    /**
     * What is left of [browser] ([AccountStore.browserOwner]) when [account] is stored in a login that goes on: the same,
     * now with the user id when the server only just said it. Null when it is not surely the same person.
     */
    internal fun browser(browser: String?, account: Account): String? = when {
        browser == null || whose(browser, account) == Whose.OTHER -> null
        whose(browser, account) == Whose.SAME || normal(browser).endsWith("|") -> of(account)
        else -> null
    }

    /** Is what [owner] says (null: nothing is known) the person of [account]? */
    fun whose(owner: String?, account: Account): Whose {
        if (owner == null) return Whose.UNKNOWN
        val (base, id) = normal(owner).let { it.substringBeforeLast('|') to it.substringAfterLast('|') }
        return when {
            base != of(account).substringBeforeLast('|') -> Whose.OTHER
            id.isEmpty() || account.userId.isEmpty() -> Whose.UNKNOWN
            id == account.userId -> Whose.SAME
            else -> Whose.OTHER
        }
    }
}

/** What the screens see of the login. */
sealed interface AccountState {
    /** Not read from the phone yet (the first moments after the app starts). */
    data object Loading : AccountState

    /**
     * No key. [base] is the address used last, to fill in the login screen; empty when there never was one.
     *
     * @property keyLeft the person logged out, but the server could not be told: this phone may still be in its list
     *   of devices. Known until the next login or the next start of the app.
     */
    data class LoggedOut(val base: String = "", val keyLeft: Boolean = false) : AccountState

    data class LoggedIn(val base: String, val userId: String) : AccountState
}

/**
 * Where the login lives on the phone. Every method reads or writes storage: call from a background thread.
 *
 * Logging out removes the key and the user id but keeps the address: that belongs to the phone, not to the account.
 */
interface AccountStore {
    /** The login, or null when there is no key or no address. */
    fun load(): Account?

    /** The address used last, also when logged out; empty when there never was one. */
    fun base(): String

    fun save(account: Account)

    /** Remembers [base] without a login (the address step of the login screen). */
    fun setBase(base: String)

    /** Forgets the key and the user id. */
    fun clearLogin()

    /**
     * Whose the notifications are that the browser still hands over after the switch-over ([Owner], docs/switch-over.md):
     * the login the app before this one had, written by the takeover. Null: nobody's, and none of them is shown.
     *
     * It ends with that login, however that goes, and does not come back when the same person logs in again: what the
     * browser has may be anybody's by then. A new key of a login that goes on keeps it ([save], [Owner.browser]).
     */
    fun browserOwner(): String?

    /** That login is over ([browserOwner]). On the disk when this returns. */
    fun endBrowser()
}

/**
 * [AccountStore] in the SharedPreferences file `tick` under the keys `base`, `token` and `userId`: exactly where the
 * current app (`Prefs.java`) keeps them. At the switch-over the native app has the same package, so it finds that
 * login and starts logged in. Other keys in that file belong to the current app and are left alone.
 *
 * The kind of the key is kept next to them under `keyKind`, a key the current app does not have: a login it made has
 * no kind, so it cannot open web pages until the person logs in again in the native app.
 *
 * @param defaultBase the address a build starts on (the app's `TICK_BASE`: the Play build, an own build), used while
 *   no address is stored, as `Prefs.base` does; empty in the general app.
 */
class PrefsAccountStore(context: Context, private val defaultBase: String = "") : AccountStore {
    private val app = context.applicationContext

    // Opened on first use (a background thread), not when the app starts.
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override fun load(): Account? {
        val base = base()
        val token = prefs.getString(TOKEN, "").orEmpty().trim()
        if (base.isEmpty() || token.isEmpty()) return null
        // The app before this one stores another key without knowing the kind (a return to it): then it is not of this key.
        val kind = prefs.getString(KEY_KIND, "").orEmpty().takeIf { prefs.getString(KIND_OF, null).let { of -> of == null || of == keyPrint(token) } }
        return Account(base, token, prefs.getString(USER_ID, "").orEmpty(), kind.orEmpty())
    }

    // One way of writing the address, whatever an older version or the build stored: it says whose the data is.
    override fun base(): String = prefs.getString(BASE, defaultBase).orEmpty().ifEmpty { defaultBase }.let { TickAddress.normalize(it) ?: it }

    override fun save(account: Account) {
        // The kind belongs to this key: a login without one removes what the key before it had.
        val browser = Owner.browser(browserOwner(), account)
        prefs.edit().putString(BASE, account.base).putString(TOKEN, account.token.trim()).putString(USER_ID, account.userId)
            .apply { if (browser == null) remove(BROWSER) else putString(BROWSER, browser) }
            .apply { if (account.kind.isEmpty()) remove(KEY_KIND).remove(KIND_OF) else putString(KEY_KIND, account.kind).putString(KIND_OF, keyPrint(account.token.trim())) }
            .commit()
    }

    override fun setBase(base: String) {
        prefs.edit().putString(BASE, base).commit()
    }

    override fun clearLogin() {
        prefs.edit().remove(TOKEN).remove(USER_ID).remove(KEY_KIND).remove(KIND_OF).remove(BROWSER).commit()
    }

    override fun browserOwner(): String? = prefs.all[BROWSER] as? String

    override fun endBrowser() {
        if (prefs.contains(BROWSER)) prefs.edit().remove(BROWSER).commit()
    }

    companion object {
        const val FILE = "tick"
        const val BASE = "base"
        const val TOKEN = "token"
        const val USER_ID = "userId"

        /** The kind of the key ([Account.kind]); absent for a key without one. */
        const val KEY_KIND = "keyKind"

        /** Which key that kind is of: a few bytes of its hash. Absent: stored by an earlier version. */
        const val KIND_OF = "keyKindOf"

        /** [AccountStore.browserOwner]. */
        const val BROWSER = "nextBrowser"
    }
}

/** Which key [token] is, without saying it: a few bytes of its hash. */
internal fun keyPrint(token: String): String = MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

/** [AccountStore] in memory: for tests. */
class MemoryAccountStore(private var account: Account? = null, private var base: String = account?.base.orEmpty(), @Volatile var browser: String? = null) : AccountStore {
    @Synchronized override fun load(): Account? = account

    @Synchronized override fun base(): String = base

    @Synchronized override fun save(account: Account) {
        browser = Owner.browser(browser, account)
        this.account = account
        base = account.base
    }

    @Synchronized override fun setBase(base: String) {
        this.base = base
    }

    @Synchronized override fun clearLogin() {
        account = null
        browser = null
    }

    override fun browserOwner(): String? = browser

    override fun endBrowser() {
        browser = null
    }
}

/** The address of a Tick as people type it. A port of `TickAddress.java` of the current app. */
object TickAddress {
    /**
     * Turns what was typed into an origin without a path: `tick.example.com/` becomes `https://tick.example.com`.
     * Only https; http is allowed for localhost alone (a debug build, a test server). Null when it is not an address.
     */
    fun normalize(input: String?): String? {
        var s = input?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (!s.contains("://")) s = "https://$s"
        val u = try {
            URI(s)
        } catch (_: Exception) {
            return null
        }
        val scheme = u.scheme?.lowercase(Locale.ROOT).orEmpty()
        val host = u.host?.lowercase(Locale.ROOT)
        if (host.isNullOrEmpty() || u.rawUserInfo != null) return null
        val local = host == "localhost" || host == "127.0.0.1"
        if (scheme != "https" && !(scheme == "http" && local)) return null
        val port = u.port
        val defaultPort = port == -1 || (scheme == "https" && port == 443) || (scheme == "http" && port == 80)
        return "$scheme://$host" + if (defaultPort) "" else ":$port"
    }

    /** The host to show (`tick.example.com`), or the address itself when it cannot be read. */
    fun host(base: String): String = try {
        URI(base).host ?: base
    } catch (_: Exception) {
        base
    }
}
