package nl.detussenpartij.tick.core.account

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.Auth
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.WebConfig
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.logic.TextCut

/**
 * What the Tick at an address offers before logging in, from `GET /api/hello`: the same conditions as its own pages
 * `/signup`, `/forgot` and `/demo` (which are not there otherwise).
 *
 * @property known the server said so. An older Tick only says it is a Tick: then the app does not know.
 * @property emptyEmail the administrator has no email address yet and logs in with an empty one; the login page says so
 *   (`login.empty_email_hint`). False on a Tick that does not name it.
 */
data class LoginOffers(
    val known: Boolean = false,
    val signup: Boolean = false,
    val forgot: Boolean = false,
    val demo: Boolean = false,
    val emptyEmail: Boolean = false,
) {
    companion object {
        val UNKNOWN = LoginOffers()
    }
}

/** Is the typed address a Tick? */
sealed interface AddressCheck {
    /** Yes; [base] is the address as the app keeps it (`https://host`), [offers] what its login page offers. */
    data class Ok(val base: String, val offers: LoginOffers = LoginOffers.UNKNOWN) : AddressCheck

    /** Not something that can be an address (or plain http to another machine). */
    data object Invalid : AddressCheck

    /** Something answers there, but it is not a Tick. */
    data class NotTick(val base: String) : AddressCheck

    /** Nothing answers there (or there is no connection). */
    data class Unreachable(val base: String) : AddressCheck
}

/** The outcome of a login. */
sealed interface LoginResult {
    data class Ok(val account: Account) : LoginResult

    /**
     * The server said no. [error] carries its i18n key: `err.login_failed` (unknown address or wrong password),
     * `err.too_many_attempts` (wait a minute), `err.account_suspended`, `err.unauthorized` (a key that does not exist),
     * `err.forbidden` (a key that may not do this, such as an inbox key or a demo account), `err.invalid_pair_code`.
     */
    data class Refused(val status: Int, val error: ServerError) : LoginResult

    /** No connection; nothing changed. */
    data object Offline : LoginResult

    /** The server failed or answered something unexpected. */
    data class Failed(val status: Int, val error: ServerError) : LoginResult

    /**
     * The login is right, but it is not (or not surely) the person whose data is on the phone, and that person still
     * has something here that the server does not have: [unsent] changes, and what features keep ([besides]: photos).
     * Nothing changed; ask first. Then either `TickRepository.loginAnyway` (it is lost) or
     * `TickRepository.loginCancel` (it stays).
     *
     * @property sure it is another account; false when the phone was never told whose it is.
     */
    data class WouldLose(val unsent: Int, val sure: Boolean, val besides: List<Unsent> = emptyList()) : LoginResult {
        /** How many things there are in [besides]. */
        val others: Int get() = besides.sumOf { it.count }
    }
}

/**
 * Logging in without the web app, with the endpoints every Tick server already has. Blocking: call from a background
 * thread. Nothing is stored here; the caller keeps the [Account] of a [LoginResult.Ok].
 *
 * @param deviceName the name the key gets on the server (Settings → Devices), e.g. "Pixel 8 (Tick Next)"; the server
 *   keeps at most 60 characters.
 */
class Login(private val api: Api, private val deviceName: String) {

    /** Step 1 (skipped by a build with a fixed address): [input] as typed, checked with `GET /api/hello`. */
    fun checkAddress(input: String): AddressCheck {
        val base = TickAddress.normalize(input) ?: return AddressCheck.Invalid
        return when (val res = api.call(base, "GET", "/api/hello")) {
            is ApiResult.Ok -> if (res.obj?.text("app") == "tick") AddressCheck.Ok(base, offers(res.obj)) else AddressCheck.NotTick(base)
            ApiResult.Offline -> AddressCheck.Unreachable(base)
            else -> AddressCheck.NotTick(base)
        }
    }

    /** What the Tick at [base] offers before logging in; [LoginOffers.UNKNOWN] when it does not say or does not answer. */
    fun offers(base: String): LoginOffers {
        val origin = TickAddress.normalize(base) ?: return LoginOffers.UNKNOWN
        val res = api.call(origin, "GET", "/api/hello") as? ApiResult.Ok ?: return LoginOffers.UNKNOWN
        return if (res.obj?.text("app") == "tick") offers(res.obj) else LoginOffers.UNKNOWN
    }

    // Only a plain `true` counts; a Tick that names none of the three does not know them.
    private fun offers(hello: JsonObject?): LoginOffers {
        if (hello == null || OFFERS.none { hello[it] is JsonPrimitive }) return LoginOffers.UNKNOWN
        fun yes(key: String) = (hello[key] as? JsonPrimitive)?.let { !it.isString && it.content == "true" } == true
        return LoginOffers(known = true, signup = yes("signup"), forgot = yes("forgot"), demo = yes("demo"), emptyEmail = yes("emptyEmail"))
    }

    /**
     * Email address and password → an API key, in four requests:
     *
     * 1. `POST /login {email, password}` gives a session cookie. It stays in this method's memory only.
     * 2. `POST /api/pair {app: true}` (with that cookie) gives a pairing code that lives two minutes.
     * 3. `POST /api/pair/redeem {code, name, kind: "app", old_key?}` (no login) trades it for a key and the user id,
     *    exactly as pairing through the web app does.
     * 4. `POST /logout` (with the cookie) ends that one session on the server; the person's other devices and browsers
     *    stay logged in. Always sent once step 1 worked, also when 2 or 3 failed; its outcome does not matter.
     *
     * `app` and `kind` ask for the key of the app itself, which may also open the Tick's own pages inside the app
     * (`core/web`). The server says in its answer what the key became (`kind`); a server from before this existed
     * ignores both fields and answers without one. That is kept as [Account.kind]: everything else works the same.
     *
     * @param oldKey the key this phone still holds for the same Tick, if any: the server revokes it.
     */
    fun withPassword(base: String, email: String, password: String, oldKey: String? = null): LoginResult = when (val door = openWithPassword(base, email, password)) {
        is Door.Open -> enter(door, oldKey)
        is Door.Closed -> door.why
    }

    /** What the first step of a login gave: a session on the server that is not a key yet, or why there is none. */
    sealed interface Door {
        /** Ended by [enter] or [leave]: one of the two always follows. Lives in memory only. */
        class Open internal constructor(val base: String, internal val session: Auth.Session) : Door

        class Closed(val why: LoginResult) : Door
    }

    /** Step 1 of [withPassword]. */
    fun openWithPassword(base: String, email: String, password: String): Door =
        when (val login = api.call(base, "POST", "/login", buildJsonObject { put("email", email.trim()); put("password", password) })) {
            is ApiResult.Ok -> login.headers("set-cookie").firstNotNullOfOrNull(::sessionCookie)?.let { Door.Open(base, Auth.Session(it)) }
                ?: Door.Closed(LoginResult.Failed(login.status, ServerError.NONE))
            else -> Door.Closed(failure(login))
        }

    /**
     * A session the Tick's own page made inside the app (making an account in the page host without a session,
     * `core/web`) → an API key: steps 2 to 4 of [withPassword]. The person then does not type the password again.
     *
     * [cookie] is `tick_session=<value>` as [webSessionCookie] read it from the page host. It is sent to [base] only,
     * stays in this method's memory, and its session is ended on the server before this returns, whatever happened:
     * what the page host still holds of it is worthless afterwards. A cookie that is not a session of this Tick (an
     * account that was suspended, a demo) gives [LoginResult.Refused] and no key.
     */
    fun withSession(base: String, cookie: String, oldKey: String? = null): LoginResult = when (val door = openWithSession(base, cookie)) {
        is Door.Open -> enter(door, oldKey)
        is Door.Closed -> door.why
    }

    /** The first step of [withSession]: nothing is sent yet. */
    fun openWithSession(base: String, cookie: String): Door {
        val origin = TickAddress.normalize(base)?.takeIf { it == base } ?: return Door.Closed(LoginResult.Failed(0, ServerError.NONE))
        val own = webSessionCookie(cookie) ?: return Door.Closed(LoginResult.Refused(401, ServerError("err.unauthorized")))
        return Door.Open(origin, Auth.Session(own))
    }

    /**
     * Whose session or key this is (`GET /config.js`), before anything on the server or the phone changes. An
     * [LoginResult.Ok] has the user id, empty when this Tick does not say; its token is empty for a session.
     */
    fun whose(door: Door.Open): LoginResult = whose(door.base, door.session, "")

    fun whose(base: String, key: String): LoginResult = whose(base, Auth.Key(key), key)

    private fun whose(base: String, auth: Auth, token: String): LoginResult = when (val res = api.call(base, "GET", "/config.js", auth = auth)) {
        is ApiResult.Ok -> LoginResult.Ok(Account(base, token, WebConfig.parse(res.body)?.text("userId").orEmpty()))
        else -> failure(res)
    }

    /** Ends the session of [door] without a key. */
    fun leave(door: Door.Open) {
        api.call(door.base, "POST", "/logout", buildJsonObject { }, door.session)
    }

    /** Steps 2 to 4 of [withPassword]: the session becomes a key, and the session ends. */
    fun enter(door: Door.Open, oldKey: String?): LoginResult {
        val base = door.base
        val session = door.session
        try {
            val pair = api.call(base, "POST", "/api/pair", buildJsonObject { put("app", true) }, session)
            val code = (pair as? ApiResult.Ok)?.obj?.text("code") ?: return failure(pair)
            val redeem = api.call(base, "POST", "/api/pair/redeem", buildJsonObject {
                put("code", code)
                put("name", deviceName)
                put("kind", Account.KIND_APP)
                if (!oldKey.isNullOrEmpty()) put("old_key", oldKey)
            })
            val answer = (redeem as? ApiResult.Ok)?.obj ?: return failure(redeem)
            val key = answer.text("key")?.trim().orEmpty()
            if (key.isEmpty()) return LoginResult.Failed(redeem.status, ServerError.NONE)
            // Only the server's own word counts: no `kind`, or another one, is an ordinary key.
            val kind = if (answer.text("kind") == Account.KIND_APP) Account.KIND_APP else ""
            return LoginResult.Ok(Account(base, key, answer.text("user_id").orEmpty(), kind))
        } finally {
            leave(door)
        }
    }

    /**
     * A pairing code somebody else made (the web app's "Connect this phone", which hands it over in a link) → an API
     * key: step 3 of [withPassword] alone. The code lives two minutes and works once.
     *
     * @param oldKey the key this phone still holds for the same Tick, if any: the server revokes it. Never the key of
     *   another Tick (the caller leaves it out when the address changes).
     */
    fun withPairCode(base: String, code: String, oldKey: String? = null): LoginResult {
        val redeem = api.call(base, "POST", "/api/pair/redeem", buildJsonObject {
            put("code", code.trim())
            put("name", deviceName)
            if (!oldKey.isNullOrEmpty()) put("old_key", oldKey)
        })
        val answer = (redeem as? ApiResult.Ok)?.obj ?: return failure(redeem)
        val key = answer.text("key")?.trim().orEmpty()
        if (key.isEmpty()) return LoginResult.Failed(redeem.status, ServerError.NONE)
        return LoginResult.Ok(Account(base, key, answer.text("user_id").orEmpty()))
    }

    /**
     * The fallback: a key made in the web app (Settings → Devices → Connect an Android phone), pasted here. Checked
     * with one request that also says whose key it is (`GET /config.js`).
     */
    fun withKey(base: String, key: String): LoginResult {
        val token = key.trim()
        if (token.isEmpty()) return LoginResult.Refused(401, ServerError("err.unauthorized"))
        return whose(base, token)
    }

    /** What became of a key that was to end ([end]). */
    enum class Ended {
        /** The server does not know it any more. */
        YES,

        /** The server answered, but the key is still there (a Tick from before `DELETE /api/keys/self`). */
        NO,

        /** No answer: it is not known. */
        UNKNOWN,
    }

    /**
     * Ends the key of [account] on its own Tick: `DELETE /api/keys/self`, sent with that key. The server then forgets
     * this phone too (Settings → Devices, the push address, its calendars). 401: the key was gone already.
     */
    fun end(account: Account): Ended {
        val res = api.call(account.base, "DELETE", "/api/keys/self", auth = Auth.Key(account.token), connectTimeoutMs = END_TIMEOUT_MS, readTimeoutMs = END_TIMEOUT_MS)
        return when (res) {
            is ApiResult.Ok -> if (res.obj?.flag("ok") == true) Ended.YES else Ended.NO
            is ApiResult.Unauthorized -> Ended.YES
            ApiResult.Offline -> Ended.UNKNOWN
            else -> Ended.NO
        }
    }

    /** One request with the key of [account], a login that is over on this phone: for a logout the app before this one did not finish. */
    internal fun last(account: Account, method: String, path: String, body: kotlinx.serialization.json.JsonObject? = null): ApiResult =
        api.call(account.base, method, path, body, Auth.Key(account.token))

    /** Takes the push address [push] off the server with the key of [account]: for a Tick that cannot [end] the key. */
    fun dropPush(account: Account, push: String) {
        api.call(
            account.base, "DELETE", "/api/push/fcm", buildJsonObject { put("token", push) }, Auth.Key(account.token),
            connectTimeoutMs = END_TIMEOUT_MS, readTimeoutMs = END_TIMEOUT_MS,
        )
    }

    private fun failure(res: ApiResult): LoginResult = when (res) {
        is ApiResult.Ok -> LoginResult.Failed(res.status, ServerError.NONE) // a 2xx without what was asked for
        is ApiResult.Unauthorized -> LoginResult.Refused(401, res.error)
        is ApiResult.Refused -> LoginResult.Refused(res.status, res.error)
        is ApiResult.Failed -> LoginResult.Failed(res.status, res.error)
        ApiResult.Offline -> LoginResult.Offline
    }

    companion object {
        const val COOKIE = "tick_session"

        /** Ending a key is a courtesy to the list of devices, not something to wait long for. */
        const val END_TIMEOUT_MS = 5_000

        /** `tick_session=<value>` out of a `Set-Cookie` header, or null when it is another cookie or an empty one. */
        fun sessionCookie(setCookie: String): String? {
            val pair = setCookie.substringBefore(';').trim()
            return pair.takeIf { it.startsWith("$COOKIE=") && it.length > COOKIE.length + 1 }
        }

        /**
         * The session cookie out of what a cookie store holds for the Tick (`name=value; name=value`, as
         * `CookieManager.getCookie` gives it): `tick_session=<value>`, or null. Strict: exactly one cookie of that
         * name, and a value as the server makes them (letters, digits and `. _ -`, not too long). Two cookies of the
         * name, or anything else in the value, is not a session the app will use.
         */
        fun webSessionCookie(jar: String?): String? {
            val found = jar.orEmpty().split(';').map { it.trim() }.filter { it.startsWith("$COOKIE=") }
            val value = found.singleOrNull()?.removePrefix("$COOKIE=") ?: return null
            return if (SESSION_VALUE.matches(value)) "$COOKIE=$value" else null
        }

        private val SESSION_VALUE = Regex("^[A-Za-z0-9._-]{16,512}$")
        private val OFFERS = listOf("signup", "forgot", "demo")

        /** The name for the key: the phone's model plus [suffix], cut to what the server keeps. */
        fun deviceName(model: String?, suffix: String = " (Tick Next)"): String {
            val name = model?.trim().orEmpty().ifEmpty { "Android" }
            return (TextCut.to(name, MAX_NAME - suffix.length) + suffix).take(MAX_NAME)
        }

        private const val MAX_NAME = 60
    }
}
