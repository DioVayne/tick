package nl.detussenpartij.tick.core.account

import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.testing.FakeTransport
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Logging in without the web app, against a fake of the server's own endpoints (`src/index.ts`: `/api/hello`, `/login`,
 * `/logout`; `src/pair.ts`: `/api/pair`, `/api/pair/redeem`).
 */
class LoginTest {
    private val base = "https://tick.test"
    private val cookie = "tick_session=abc.def"

    /** The server's side of a login; a test replaces one step with its own answer. */
    private var onLogin: (HttpRequest) -> HttpResponse =
        { json("""{"ok":true}""", headers = mapOf("set-cookie" to listOf("$cookie; Path=/; Max-Age=2592000; HttpOnly; Secure; SameSite=Lax"))) }
    private var onPair: (HttpRequest) -> HttpResponse = { json("""{"id":"p1","code":"483920","expires_at":"2030-01-07T09:02:00.000Z"}""", 201) }
    private var onRedeem: (HttpRequest) -> HttpResponse = { json("""{"key":"tick_newkey","user_id":"u1"}""", 201) }

    private val transport = FakeTransport { r ->
        when (r.line()) {
            "GET /api/hello" -> json("""{"app":"tick"}""")
            "POST /login" -> onLogin(r)
            "POST /api/pair" -> if (r.headers["Cookie"] == cookie) onPair(r) else refusal(401, "err.unauthorized")
            "POST /api/pair/redeem" -> onRedeem(r)
            "POST /logout" -> json("""{"ok":true}""")
            "GET /config.js" -> if (r.headers["Authorization"] == "Bearer tick_pasted") json("export default {\"userId\":\"u7\",\"timeZone\":\"Europe/Amsterdam\"};\n") else refusal(401, "err.unauthorized")
            else -> refusal(404, "err.not_found")
        }
    }
    private val login = Login(Api(transport), Login.deviceName("Pixel 8"))

    // ---------- the address ----------

    /** As `TickAddressTest.java` of the current app. */
    @Test fun `an address as people type it becomes an origin`() {
        assertEquals("https://tick.example.com", TickAddress.normalize(" tick.example.com/ "))
        assertEquals("https://t.example", TickAddress.normalize("https://T.Example/login?x=1#y"))
        assertEquals("https://t.example:8443", TickAddress.normalize("https://t.example:8443/"))
        assertEquals("https://t.example", TickAddress.normalize("https://t.example:443"))
        assertEquals("http://localhost:8787", TickAddress.normalize("http://localhost:8787"))
        assertEquals("http://127.0.0.1:8799", TickAddress.normalize("http://127.0.0.1:8799/"))
        assertNull("plain http only for this machine", TickAddress.normalize("http://t.example"))
        for (bad in listOf(null, "   ", "ftp://t.example", "javascript:alert(1)", "https://user@t.example", "https://exa mple.com")) assertNull(bad, TickAddress.normalize(bad))
        assertEquals("t.example", TickAddress.host("https://t.example"))
    }

    @Test fun `checking the address asks api hello`() {
        assertEquals(AddressCheck.Ok(base), login.checkAddress("Tick.Test/"))
        assertEquals(listOf("GET /api/hello"), transport.lines())
        assertEquals(AddressCheck.Invalid, login.checkAddress("http://tick.test"))
        assertEquals(AddressCheck.Invalid, login.checkAddress(""))
        transport.handler = { json("<html>Some other site</html>") }
        assertEquals(AddressCheck.NotTick(base), login.checkAddress(base))
        transport.handler = { json("""{"app":"other"}""") }
        assertEquals(AddressCheck.NotTick(base), login.checkAddress(base))
        transport.handler = { refusal(404, "x") }
        assertEquals(AddressCheck.NotTick(base), login.checkAddress(base))
        transport.handler = { throw IOException("no route") }
        assertEquals(AddressCheck.Unreachable(base), login.checkAddress(base))
    }

    // ---------- email and password ----------

    @Test fun `email and password become a key in four requests, and only that session ends`() {
        val result = login.withPassword(base, " sam@example.test ", "correct horse")
        assertEquals(LoginResult.Ok(Account(base, "tick_newkey", "u1")), result)
        assertEquals(listOf("POST /login", "POST /api/pair", "POST /api/pair/redeem", "POST /logout"), transport.lines())
        val (signIn, pair, redeem, signOut) = transport.requests
        assertEquals("""{"email":"sam@example.test","password":"correct horse"}""", signIn.body)
        assertNull(signIn.headers["Cookie"])
        assertEquals(cookie, pair.headers["Cookie"])
        // Redeeming needs no login: the code is the proof. The key gets the phone's name.
        assertNull(redeem.headers["Cookie"])
        assertNull(redeem.headers["Authorization"])
        assertEquals("""{"code":"483920","name":"Pixel 8 (Tick Next)","kind":"app"}""", redeem.body)
        assertEquals("the session of this login, nobody else's", cookie, signOut.headers["Cookie"])
    }

    // ---------- the key of the app itself (web pages in the app) ----------

    @Test fun `the login asks for the key of the app itself, at both steps`() {
        login.withPassword(base, "sam@example.test", "pw")
        assertEquals("""{"app":true}""", transport.requests[1].body)
        assertEquals("""{"code":"483920","name":"Pixel 8 (Tick Next)","kind":"app"}""", transport.requests[2].body)
    }

    @Test fun `a server that gives the app's key says so, and that is kept with the account`() {
        onRedeem = { json("""{"key":"tick_newkey","user_id":"u1","kind":"app"}""", 201) }
        val account = (login.withPassword(base, "sam@example.test", "pw") as LoginResult.Ok).account
        assertEquals(Account(base, "tick_newkey", "u1", "app"), account)
        assertTrue(account.opensWebPages)
    }

    @Test fun `a server from before answers without a kind - the login works, web pages do not`() {
        // The answer of a Tick that does not know the field: exactly what it always was.
        val account = (login.withPassword(base, "sam@example.test", "pw") as LoginResult.Ok).account
        assertEquals("", account.kind)
        assertFalse(account.opensWebPages)
        assertEquals("tick_newkey", account.token)
    }

    @Test fun `only the server's exact word makes an app key`() {
        for (answer in listOf(""""kind":"full"""", """"kind":"APP"""", """"kind":"inbox"""", """"kind":true""", """"kind":null""", """"kind":["app"]""", """"app":true""")) {
            onRedeem = { json("""{"key":"tick_newkey","user_id":"u1",$answer}""", 201) }
            val account = (login.withPassword(base, "sam@example.test", "pw") as LoginResult.Ok).account
            assertFalse(answer, account.opensWebPages)
            assertEquals(answer, "", account.kind)
        }
    }

    @Test fun `a pasted key is never the app's key`() {
        val account = (login.withKey(base, "tick_pasted") as LoginResult.Ok).account
        assertEquals("", account.kind)
        assertFalse(account.opensWebPages)
    }

    @Test fun `the account never prints its key, with a kind or without`() {
        assertEquals("Account(base=$base, userId=u1, token=***)", Account(base, "tick_secret", "u1", "app").toString())
    }

    @Test fun `the key this phone still had goes along, so the server removes it`() {
        login.withPassword(base, "sam@example.test", "pw", oldKey = "tick_old")
        assertEquals("""{"code":"483920","name":"Pixel 8 (Tick Next)","kind":"app","old_key":"tick_old"}""", transport.requests[2].body)
    }

    @Test fun `a wrong password, too many tries and a blocked account come back with the server's key`() {
        onLogin = { refusal(401, "err.login_failed", "Wrong email address or password") }
        assertEquals(LoginResult.Refused(401, ServerError("err.login_failed", emptyMap(), "Wrong email address or password")), login.withPassword(base, "sam@example.test", "nope"))
        assertEquals("no session, so nothing to end", listOf("POST /login"), transport.lines())

        onLogin = { refusal(429, "err.too_many_attempts") }
        assertEquals("err.too_many_attempts", (login.withPassword(base, "sam@example.test", "nope") as LoginResult.Refused).error.key)
        onLogin = { json("""{"error":"x","key":"err.account_suspended","vars":{"email":"admin@example.test"}}""", 403) }
        val suspended = login.withPassword(base, "sam@example.test", "pw") as LoginResult.Refused
        assertEquals(403, suspended.status)
        assertEquals(mapOf("email" to "admin@example.test"), suspended.error.vars)
    }

    @Test fun `when a later step fails the session is still ended`() {
        onPair = { refusal(403, "err.forbidden") }
        assertEquals(LoginResult.Refused(403, ServerError("err.forbidden", emptyMap(), "no")), login.withPassword(base, "sam@example.test", "pw"))
        assertEquals(listOf("POST /login", "POST /api/pair", "POST /logout"), transport.lines())

        transport.clear()
        onPair = { json("""{"id":"p1","code":"483920"}""", 201) }
        onRedeem = { refusal(400, "err.invalid_pair_code") }
        assertEquals("err.invalid_pair_code", (login.withPassword(base, "sam@example.test", "pw") as LoginResult.Refused).error.key)
        assertEquals("POST /logout", transport.lines().last())

        transport.clear()
        onRedeem = { HttpResponse(500, "") }
        assertEquals(LoginResult.Failed(500, ServerError.NONE), login.withPassword(base, "sam@example.test", "pw"))
        assertEquals("POST /logout", transport.lines().last())
    }

    @Test fun `no connection, or an answer that makes no sense`() {
        onLogin = { throw IOException("offline") }
        assertEquals(LoginResult.Offline, login.withPassword(base, "sam@example.test", "pw"))
        onLogin = { json("""{"ok":true}""") } // no cookie
        assertEquals(LoginResult.Failed(200, ServerError.NONE), login.withPassword(base, "sam@example.test", "pw"))
        onLogin = { json("""{"ok":true}""", headers = mapOf("set-cookie" to listOf("other=1", "$cookie; Path=/"))) }
        onRedeem = { json("""{"key":""}""", 201) }
        assertEquals(LoginResult.Failed(201, ServerError.NONE), login.withPassword(base, "sam@example.test", "pw"))
    }

    @Test fun `the session cookie is read from Set-Cookie and nothing else`() {
        assertEquals("tick_session=v1.abc", Login.sessionCookie("tick_session=v1.abc; Path=/; HttpOnly; Secure"))
        assertNull(Login.sessionCookie("tick_session=; Max-Age=0"))
        assertNull(Login.sessionCookie("other=1; Path=/"))
    }

    // ---------- a pasted key ----------

    @Test fun `a pasted key is checked with one request that also says whose it is`() {
        assertEquals(LoginResult.Ok(Account(base, "tick_pasted", "u7")), login.withKey(base, "  tick_pasted\n"))
        assertEquals(listOf("GET /config.js"), transport.lines())
        val refused = login.withKey(base, "tick_wrong") as LoginResult.Refused
        assertEquals(401, refused.status)
        assertEquals("err.unauthorized", refused.error.key)
        transport.clear()
        assertTrue(login.withKey(base, "  ") is LoginResult.Refused)
        assertEquals("an empty key is not sent", emptyList<String>(), transport.lines())
    }

    // ---------- a pairing code from a link ----------

    @Test fun `a pairing code is traded for a key in one request, without logging in`() {
        assertEquals(LoginResult.Ok(Account(base, "tick_newkey", "u1")), login.withPairCode(base, " 483920 ", oldKey = "tick_old"))
        assertEquals(listOf("POST /api/pair/redeem"), transport.lines())
        val sent = transport.requests.single()
        assertEquals("""{"code":"483920","name":"Pixel 8 (Tick Next)","old_key":"tick_old"}""", sent.body)
        assertNull("no cookie and no key: the code is the proof", sent.headers["Cookie"] ?: sent.headers["Authorization"])

        transport.clear()
        login.withPairCode(base, "483920")
        assertEquals("without an old key nothing is revoked", """{"code":"483920","name":"Pixel 8 (Tick Next)"}""", transport.requests.single().body)
    }

    @Test fun `a pairing code that is used, too old or not answered gives no account`() {
        onRedeem = { refusal(400, "err.invalid_pair_code") }
        val refused = login.withPairCode(base, "000000") as LoginResult.Refused
        assertEquals("err.invalid_pair_code", refused.error.key)
        onRedeem = { json("""{"user_id":"u1"}""", 201) }
        assertTrue("an answer without a key", login.withPairCode(base, "483920") is LoginResult.Failed)
        onRedeem = { throw IOException("no network") }
        assertEquals(LoginResult.Offline, login.withPairCode(base, "483920"))
    }

    @Test fun `the key is named after the phone, within what the server keeps`() {
        assertEquals("Pixel 8 (Tick Next)", Login.deviceName("Pixel 8"))
        assertEquals("Android (Tick Next)", Login.deviceName(" "))
        val long = Login.deviceName("X".repeat(100))
        assertEquals(60, long.length)
        assertTrue(long.endsWith(" (Tick Next)"))
        assertFalse(Login.deviceName(null).isEmpty())
    }

    // ---------- what the Tick offers before logging in ----------

    @Test fun `the address check also says what the login page of that Tick offers`() {
        transport.handler = { json("""{"app":"tick","signup":true,"forgot":true,"demo":false}""") }
        assertEquals(AddressCheck.Ok(base, LoginOffers(known = true, signup = true, forgot = true, demo = false)), login.checkAddress(base))
        assertEquals(LoginOffers(known = true, signup = true, forgot = true), login.offers(base))
        transport.handler = { json("""{"app":"tick","signup":false,"forgot":false,"demo":true}""") }
        assertEquals(LoginOffers(known = true, demo = true), login.offers(base))
    }

    @Test fun `an older Tick does not say, and only a plain true is a yes`() {
        assertEquals("the fake above answers as an older Tick", AddressCheck.Ok(base, LoginOffers.UNKNOWN), login.checkAddress(base))
        assertFalse(login.offers(base).known)
        transport.handler = { json("""{"app":"tick","signup":"true","forgot":1,"demo":"yes"}""") }
        assertEquals(LoginOffers(known = true), login.offers(base))
        // Not a Tick, no answer, or not an address: nothing is offered.
        transport.handler = { json("""{"app":"other","signup":true}""") }
        assertEquals(LoginOffers.UNKNOWN, login.offers(base))
        transport.handler = { throw IOException("no route") }
        assertEquals(LoginOffers.UNKNOWN, login.offers(base))
        assertEquals(LoginOffers.UNKNOWN, login.offers("http://tick.test"))
    }

    @Test fun `a Tick whose administrator has no email address yet says so, and only a plain true counts`() {
        val rest = "\"signup\":false,\"forgot\":true,\"demo\":false"
        val without = LoginOffers(known = true, forgot = true)
        transport.handler = { json("{\"app\":\"tick\",$rest,\"emptyEmail\":true}") }
        assertEquals(AddressCheck.Ok(base, without.copy(emptyEmail = true)), login.checkAddress(base))
        assertEquals(without.copy(emptyEmail = true), login.offers(base))
        for (value in listOf("false", "\"true\"", "1", "null", "{}", "[true]")) {
            transport.handler = { json("{\"app\":\"tick\",$rest,\"emptyEmail\":$value}") }
            assertEquals(value, AddressCheck.Ok(base, without), login.checkAddress(base))
            assertEquals(value, without, login.offers(base))
        }
        transport.handler = { json("{\"app\":\"tick\",$rest}") }
        assertEquals("every Tick of today", without, login.offers(base))
    }

    @Test fun `an empty email address goes to the server as the web page sends it`() {
        for (typed in listOf("", "  ")) {
            transport.requests.clear()
            assertEquals(LoginResult.Ok(Account(base, "tick_newkey", "u1")), login.withPassword(base, typed, "correct horse"))
            assertEquals("{\"email\":\"\",\"password\":\"correct horse\"}", transport.requests.first().body)
        }
    }

    // ---------- a session the Tick's own page made (an account made inside the app) ----------

    private val webCookie = "tick_session=1798761600000.3f0b2c1a-aaaa-bbbb-cccc-0123456789ab.1.sid123." + "ab12".repeat(16)

    private fun webServer(onPair: (HttpRequest) -> HttpResponse = { json("""{"id":"p1","code":"483920"}""", 201) }) {
        transport.handler = { r ->
            when (r.line()) {
                "POST /api/pair" -> if (r.headers["Cookie"] == webCookie) onPair(r) else refusal(401, "err.unauthorized")
                "POST /api/pair/redeem" -> json("""{"key":"tick_webkey","user_id":"u9","kind":"app"}""", 201)
                "POST /logout" -> json("""{"ok":true}""")
                else -> refusal(404, "err.not_found")
            }
        }
    }

    @Test fun `a session of the page becomes the app's key in three requests, and that session ends`() {
        webServer()
        val result = login.withSession(base, webCookie, oldKey = "tick_old")
        assertEquals(LoginResult.Ok(Account(base, "tick_webkey", "u9", Account.KIND_APP)), result)
        assertEquals("no password is sent anywhere", listOf("POST /api/pair", "POST /api/pair/redeem", "POST /logout"), transport.lines())
        val (pair, redeem, signOut) = transport.requests
        assertEquals(webCookie, pair.headers["Cookie"])
        assertEquals("""{"app":true}""", pair.body)
        assertNull("redeeming needs no login", redeem.headers["Cookie"])
        assertEquals("""{"code":"483920","name":"Pixel 8 (Tick Next)","kind":"app","old_key":"tick_old"}""", redeem.body)
        assertEquals(webCookie, signOut.headers["Cookie"])
        for (r in transport.requests) assertTrue("only to the Tick that was typed: ${r.url}", r.url.startsWith("$base/"))
    }

    @Test fun `a session the server does not take gives no key, and is still ended`() {
        // A suspended account, a session that ran out, a cookie somebody made up: 401.
        webServer(onPair = { refusal(401, "err.unauthorized") })
        val gone = login.withSession(base, webCookie) as LoginResult.Refused
        assertEquals(401 to "err.unauthorized", gone.status to gone.error.key)
        assertEquals(listOf("POST /api/pair", "POST /logout"), transport.lines())
        transport.requests.clear()
        // A demo account may not pair: 403.
        webServer(onPair = { refusal(403, "err.demo_blocked") })
        val demo = login.withSession(base, webCookie) as LoginResult.Refused
        assertEquals(403 to "err.demo_blocked", demo.status to demo.error.key)
        assertEquals(listOf("POST /api/pair", "POST /logout"), transport.lines())
    }

    @Test fun `what is not a session cookie, or not the app's own address, sends nothing at all`() {
        webServer()
        for (cookie in listOf("", "tick_session=", "other=1", "tick_session=short", "$webCookie; tick_session=second-session-value-000", "tick_session=bad value with spaces 123", "$webCookie\r\nX-Evil: 1")) {
            assertEquals(cookie, LoginResult.Refused(401, ServerError("err.unauthorized")), login.withSession(base, cookie))
        }
        for (address in listOf("http://tick.test", "tick.test", "$base/", "https://user@tick.test", "javascript:alert(1)", "")) {
            assertEquals(address, LoginResult.Failed(0, ServerError.NONE), login.withSession(address, webCookie))
        }
        assertEquals(emptyList<String>(), transport.lines())
    }

    @Test fun `without a connection nothing changed`() {
        transport.handler = { throw IOException("no route") }
        assertEquals(LoginResult.Offline, login.withSession(base, webCookie))
    }
}
