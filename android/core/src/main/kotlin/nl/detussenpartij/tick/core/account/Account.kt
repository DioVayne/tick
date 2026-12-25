package nl.detussenpartij.tick.core.account

import android.content.Context
import android.content.SharedPreferences
import java.net.URI
import java.util.Locale

/**
 * The Tick this phone is logged in to: its address, the API key and whose key it is.
 *
 * @property base `https://host[:port]`, no trailing slash.
 * @property token the API key (`tick_…`), sent as `Authorization: Bearer`.
 * @property userId the account's id on that Tick; empty for a key from before the server said whose it was.
 */
data class Account(val base: String, val token: String, val userId: String) {
    /** Never the key itself: this may end up in a log or a crash report. */
    override fun toString(): String = "Account(base=$base, userId=$userId, token=***)"
}

/** What the screens see of the login. */
sealed interface AccountState {
    /** Not read from the phone yet (the first moments after the app starts). */
    data object Loading : AccountState

    /** No key. [base] is the address used last, to fill in the login screen; empty when there never was one. */
    data class LoggedOut(val base: String = "") : AccountState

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
}

/**
 * [AccountStore] in the SharedPreferences file `tick` under the keys `base`, `token` and `userId`: exactly where the
 * current app (`Prefs.java`) keeps them. At the switch-over the native app has the same package, so it finds that
 * login and starts logged in. Other keys in that file belong to the current app and are left alone.
 *
 * @param defaultBase the address a build is fixed on (the app's `TICK_BASE`: the Play build, an own build), used while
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
        return Account(base, token, prefs.getString(USER_ID, "").orEmpty())
    }

    override fun base(): String = prefs.getString(BASE, defaultBase).orEmpty().ifEmpty { defaultBase }

    override fun save(account: Account) {
        prefs.edit().putString(BASE, account.base).putString(TOKEN, account.token.trim()).putString(USER_ID, account.userId).commit()
    }

    override fun setBase(base: String) {
        prefs.edit().putString(BASE, base).commit()
    }

    override fun clearLogin() {
        prefs.edit().remove(TOKEN).remove(USER_ID).commit()
    }

    companion object {
        const val FILE = "tick"
        const val BASE = "base"
        const val TOKEN = "token"
        const val USER_ID = "userId"
    }
}

/** [AccountStore] in memory: for tests. */
class MemoryAccountStore(private var account: Account? = null, private var base: String = account?.base.orEmpty()) : AccountStore {
    @Synchronized override fun load(): Account? = account

    @Synchronized override fun base(): String = base

    @Synchronized override fun save(account: Account) {
        this.account = account
        base = account.base
    }

    @Synchronized override fun setBase(base: String) {
        this.base = base
    }

    @Synchronized override fun clearLogin() {
        account = null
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
