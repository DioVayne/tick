package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.LoginOffers
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.web.WebLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Asking the one-time link for a web page in the app (`TickRepository.webLink`, `POST /api/app/weblogin`): what is
 * sent, what every answer of the server becomes, and that nothing is opened that the server did not make itself.
 */
class TickRepositoryWebTest {
    private val base = "https://tick.test"
    private val token = "A".repeat(43)
    private val appAccount = Account(base, "tick_test", "u1", Account.KIND_APP)

    private fun rig(account: Account? = appAccount, answer: (HttpRequest) -> HttpResponse = { json("""{"url":"$base/app-login/$token","link":"/app-login/$token","expires_at":"2030-01-07T09:01:00.000Z"}""", 201) }) =
        Rig(account = account).also { rig -> rig.server.intercept = { r -> if (r.line() == "POST /api/app/weblogin") answer(r) else null } }

    private fun Rig.asked() = transport.requests.filter { it.line() == "POST /api/app/weblogin" }

    @Test fun `the app's key asks a link for the path, and gets the address to open`() = runBlocking {
        val rig = rig()
        val link = rig.repo.webLink("/?settings=account&app=native&theme=dark")
        assertEquals("$base/app-login/$token", (link as WebLink.Ok).url)
        val request = rig.asked().single()
        assertEquals("""{"path":"/?settings=account&app=native&theme=dark"}""", request.body)
        assertEquals("with the key, as every call of the app", "Bearer tick_test", request.headers["Authorization"])
        assertEquals("$base/api/app/weblogin", request.url)
    }

    @Test fun `a login without the app's key is told to log in again, and the server is not asked`() = runBlocking {
        val rig = rig(account = Rig.ACCOUNT)
        assertEquals(WebLink.NeedsLogin, rig.repo.webLink("/?settings=account"))
        assertEquals(emptyList<HttpRequest>(), rig.asked())
        assertEquals("nobody is logged out for it", AccountState.LoggedIn(base, "u1"), rig.repo.account.value)
    }

    @Test fun `a path that is not on the Tick itself never leaves the phone`() = runBlocking {
        val rig = rig()
        for (path in listOf("//evil.example", "/\\evil.example", "https://evil.example/", "/%2f%2fevil.example", "/../admin", "settings", "", "javascript:alert(1)", "/a b")) {
            assertEquals(path, WebLink.Failed, rig.repo.webLink(path))
        }
        assertEquals(emptyList<HttpRequest>(), rig.asked())
    }

    @Test fun `the server saying this key may not means log in again`() = runBlocking {
        // The phone thought it had the app's key; the server knows better (an older server never says this).
        val rig = rig { refusal(403, "err.app_key_only") }
        assertEquals(WebLink.NeedsLogin, rig.repo.webLink("/?settings=data"))
        assertEquals(AccountState.LoggedIn(base, "u1"), rig.repo.account.value)
    }

    @Test fun `every other no is a failure, not a reason to log in again`() = runBlocking {
        for (answer in listOf<(HttpRequest) -> HttpResponse>(
            { refusal(403, "err.forbidden") },
            { refusal(429, "err.too_many_attempts") },
            { refusal(404, "err.not_found") },
            { refusal(400, "err.invalid_json") },
            { HttpResponse(500, "") },
            { HttpResponse(405, "") },
        )) {
            assertEquals(WebLink.Failed, rig(answer = answer).repo.webLink("/?settings=data"))
        }
    }

    @Test fun `no connection is said as it is`() = runBlocking {
        val rig = rig()
        rig.server.offline = true
        assertEquals(WebLink.Offline, rig.repo.webLink("/?settings=data"))
    }

    @Test fun `the link is always on the Tick the app is logged in to, whatever address the answer names`() = runBlocking {
        // A server behind a proxy, or a local one, may see its own address differently: the path is what counts.
        val rig = rig { json("""{"url":"http://localhost/app-login/$token","link":"/app-login/$token"}""", 201) }
        assertEquals("$base/app-login/$token", (rig.repo.webLink("/?settings=data") as WebLink.Ok).url)
        // And an answer cannot send the page host anywhere else, whatever it says.
        val evil = rig { json("""{"url":"https://evil.example/app-login/$token","link":"/app-login/$token"}""", 201) }
        assertEquals("$base/app-login/$token", (evil.repo.webLink("/?settings=data") as WebLink.Ok).url)
    }

    @Test fun `only a link as the server makes them is handed on`() = runBlocking {
        val bad = listOf(
            "//evil.example/app-login/$token", "@evil.example/app-login/$token", ".evil.example/app-login/$token", ":8443/app-login/$token",
            "https://evil.example/app-login/$token", "https://tick.test/app-login/$token", "/app-login/$token?next=https://evil.example", "/app-login/$token#x",
            "/app-login/short", "/app-login/", "/app-login/$token/", "/app-login/${token}A", "/app-login/../login", "/app-login/${"A".repeat(42)}%",
            "/login", "/", "/x/app-login/$token", "\\\\evil.example/app-login/$token", "/app-login/${"A".repeat(42)}\\",
            "intent://tick.test/app-login/$token#Intent;scheme=https;end", "javascript:alert(1)", "file:///data/x", "",
        )
        for (link in bad) {
            val rig = rig { json(buildJsonObject { put("link", link) }.toString(), 201) }
            assertEquals(link, WebLink.Failed, rig.repo.webLink("/?settings=data"))
        }
        // No path in the answer (only an address, or nothing that makes sense): nothing is opened.
        for (body in listOf("{}", """{"url":"$base/app-login/$token"}""", """{"link":null}""", """{"link":42}""", """{"link":["/app-login/$token"]}""", "[]", "not json", "")) {
            assertEquals(body, WebLink.Failed, rig { json(body, 201) }.repo.webLink("/?settings=data"))
        }
    }

    @Test fun `a key the server no longer knows is found out by the sync, the usual way`() = runBlocking {
        val rig = rig { refusal(401, "err.unauthorized") }
        rig.server.token = "tick_another" // the key was removed on the server
        assertEquals(WebLink.Failed, rig.repo.webLink("/?settings=data"))
        // The sync that followed got its own 401 and forgot the account.
        assertEquals(AccountState.LoggedOut(base), rig.repo.account.value)
    }

    @Test fun `nobody logged in - nothing is asked`() = runBlocking {
        val rig = rig(account = null)
        assertEquals(WebLink.Failed, rig.repo.webLink("/?settings=data"))
        assertEquals(emptyList<HttpRequest>(), rig.asked())
    }

    @Test fun `a link never shows up in a log line`() = runBlocking {
        val link = rig().repo.webLink("/?settings=data")
        assertTrue(link is WebLink.Ok)
        assertFalse(token in link.toString())
    }

    // ---------- can this login open web pages at all ----------

    @Test fun `the app knows whether this login can open web pages, and follows every change of the login`() = runBlocking {
        val app = rig()
        app.repo.load()
        assertTrue(app.repo.opensWebPages.value)
        app.repo.logout()
        assertFalse("logged out: no pages", app.repo.opensWebPages.value)

        val old = rig(account = Rig.ACCOUNT)
        old.repo.load()
        assertFalse("a login from before the app's own key, or a pasted key: the map is not offered", old.repo.opensWebPages.value)
        val none = rig(account = null)
        none.repo.load()
        assertFalse(none.repo.opensWebPages.value)
    }

    // ---------- an account made in the page host without a session ----------

    private val webCookie = "tick_session=1798761600000.3f0b2c1a-aaaa-bbbb-cccc-0123456789ab.1.sid123." + "ab12".repeat(16)

    private fun signupRig(account: Account? = null, pair: (HttpRequest) -> HttpResponse = { json("""{"id":"p1","code":"483920"}""", 201) }) =
        Rig(account = account).also { rig ->
            rig.server.intercept = { r ->
                when (r.line()) {
                    "POST /api/pair" -> if (r.headers["Cookie"] == webCookie) pair(r) else refusal(401, "err.unauthorized")
                    // From here on the server knows the new key (and no longer the old one).
                    "POST /api/pair/redeem" -> json("""{"key":"tick_webkey","user_id":"u9","kind":"app"}""", 201).also { rig.server.token = "tick_webkey" }
                    "POST /logout" -> json("""{"ok":true}""")
                    else -> null
                }
            }
        }

    private fun Rig.loginLines() = transport.lines().filter { it.startsWith("POST /api/pair") || it == "POST /logout" || it == "POST /login" }

    @Test fun `the session of a new account becomes the login of the app, without a password`() = runBlocking {
        val rig = signupRig()
        val result = rig.repo.loginWithWebSession(base, webCookie)
        assertEquals(LoginResult.Ok(Account(base, "tick_webkey", "u9", Account.KIND_APP)), result)
        assertEquals(listOf("POST /api/pair", "POST /api/pair/redeem", "POST /logout"), rig.loginLines())
        assertEquals(AccountState.LoggedIn(base, "u9"), rig.repo.account.value)
        assertEquals(Account(base, "tick_webkey", "u9", Account.KIND_APP), rig.accounts.load())
        assertTrue("this login can open web pages", rig.repo.opensWebPages.value)
        // The cookie went to the pairing and the logout only, on the typed Tick; the key is what the app uses after.
        val withCookie = rig.transport.requests.filter { it.headers["Cookie"] != null }
        assertEquals(listOf("POST /api/pair", "POST /logout"), withCookie.map { it.line() })
        for (r in rig.transport.requests) assertTrue(r.url, r.url.startsWith("$base/"))
        assertFalse("the cookie is not kept with the account", rig.accounts.load().toString().contains("3f0b2c1a"))
    }

    @Test fun `the key this phone held for the same Tick is handed in, never to another Tick`() = runBlocking {
        val same = signupRig(account = appAccount)
        same.repo.loginWithWebSession(base, webCookie)
        assertTrue(same.transport.requests.single { it.line() == "POST /api/pair/redeem" }.body!!.contains(""""old_key":"tick_test""""))
        val other = signupRig(account = Account("https://other.test", "tick_other", "u5", Account.KIND_APP))
        other.repo.loginWithWebSession(base, webCookie)
        assertFalse(other.transport.requests.single { it.line() == "POST /api/pair/redeem" }.body!!.contains("old_key"))
    }

    @Test fun `a session the server refuses logs nobody in and changes nothing on the phone`() = runBlocking {
        for (answer in listOf<(HttpRequest) -> HttpResponse>({ refusal(401, "err.unauthorized") }, { refusal(403, "err.demo_blocked") }, { refusal(429, "err.too_many_attempts") }, { HttpResponse(500, "") })) {
            val rig = signupRig(account = appAccount, pair = answer)
            rig.repo.load()
            val result = rig.repo.loginWithWebSession(base, webCookie)
            assertFalse(result is LoginResult.Ok)
            assertEquals("who was logged in stays logged in", AccountState.LoggedIn(base, "u1"), rig.repo.account.value)
            assertEquals(appAccount, rig.accounts.load())
            assertEquals("the session is ended all the same", listOf("POST /api/pair", "POST /logout"), rig.loginLines())
        }
    }

    @Test fun `an address or a cookie that is not right sends nothing`() = runBlocking {
        val rig = signupRig()
        for (address in listOf("http://evil.example", "javascript:alert(1)", "", "https://user@tick.test")) assertFalse(address, rig.repo.loginWithWebSession(address, webCookie) is LoginResult.Ok)
        for (cookie in listOf("", "other=1", "tick_session=", "$webCookie; tick_session=another-session-value-0001", "tick_session=bad value")) assertFalse(cookie, rig.repo.loginWithWebSession(base, cookie) is LoginResult.Ok)
        assertEquals(emptyList<String>(), rig.loginLines())
        assertEquals(AccountState.LoggedOut(), rig.repo.account.value)
    }

    @Test fun `what the Tick offers before logging in is asked without a login`() = runBlocking {
        val rig = Rig(account = null)
        rig.server.intercept = { r -> if (r.line() == "GET /api/hello") json("""{"app":"tick","signup":true,"forgot":false,"demo":true}""") else null }
        assertEquals(LoginOffers(known = true, signup = true, forgot = false, demo = true), rig.repo.loginOffers(base))
        val hello = rig.transport.requests.single { it.line() == "GET /api/hello" }
        assertEquals(null, hello.headers["Authorization"])
        assertEquals(null, hello.headers["Cookie"])
    }
}
