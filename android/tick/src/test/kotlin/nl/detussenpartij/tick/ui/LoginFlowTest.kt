package nl.detussenpartij.tick.ui

import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.taskedit.ForLogin
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.web.WebHost
import nl.detussenpartij.tick.feature.account.BuildAddress
import nl.detussenpartij.tick.feature.account.LoginDraft
import nl.detussenpartij.tick.feature.account.LoginScreen
import nl.detussenpartij.tick.feature.attachments.AttachHub
import nl.detussenpartij.tick.feature.attachments.AttachPaths
import nl.detussenpartij.tick.screenshots.Gate
import nl.detussenpartij.tick.screenshots.SampleServer
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.URI

/**
 * The login screen and the Tick's own pages for someone without a login: what the Tick offers decides the links,
 * making an account and a forgotten password open in the app without a session, the demo goes to the browser, and an
 * account made on the page logs the app in with that page's session, once. Driven as a person would, on a made-up
 * Tick; the page itself is the Tick's and is played here by telling the page host where it went.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LoginFlowTest {
    private val base = SampleTick.BASE
    private val session = "tick_session=1798761600000.3f0b2c1a-aaaa-bbbb-cccc-0123456789ab.1.sid123." + "ab12".repeat(16)

    /** The Tick before logging in: what it offers, and the three requests that trade a session for the app's key. */
    private class LoginServer(private val inner: SampleServer) : HttpTransport {
        @Volatile var hello = """{"app":"tick","signup":true,"forgot":true,"demo":true}"""
        @Volatile var pair: () -> HttpResponse = { HttpResponse(201, """{"id":"p1","code":"483920"}""") }

        /** The server took the phone's key away. */
        @Volatile var revoked = false

        /** Who the password is of; null: it is wrong. */
        @Volatile var user: String? = null
        val asked = ArrayList<String>()

        /** What `/api/hello` says at another address than [base]; null: nothing answers there. */
        @Volatile var elsewhere: String? = hello

        /** The bodies of the logins. */
        val typed = ArrayList<String?>()
        val cookies = ArrayList<String?>()

        override fun send(request: HttpRequest): HttpResponse {
            val path = URI(request.url).rawPath
            val post = request.method == "POST"
            return when {
                revoked && request.headers["Authorization"] != null -> HttpResponse(401, """{"error":"no","key":"err.unauthorized","vars":{}}""")
                path == "/api/hello" -> HttpResponse(200, if (request.url.startsWith(SampleTick.BASE)) hello else elsewhere ?: throw IOException("no route"))
                post && path == "/api/pair" -> {
                    asked += "pair ${request.body}"
                    cookies += request.headers["Cookie"]
                    pair()
                }
                post && path == "/api/pair/redeem" -> {
                    asked += "redeem"
                    cookies += request.headers["Cookie"]
                    HttpResponse(201, """{"key":"tick_sample","user_id":"${user ?: "u1"}","kind":"app"}""")
                }
                post && path == "/logout" -> {
                    asked += "logout"
                    cookies += request.headers["Cookie"]
                    HttpResponse(200, """{"ok":true}""")
                }
                post && path == "/login" -> {
                    asked += "login"
                    typed += request.body
                    if (user == null) HttpResponse(401, """{"error":"no","key":"err.login_failed","vars":{}}""")
                    else HttpResponse(200, """{"ok":true}""", mapOf("set-cookie" to listOf("tick_session=1798761600000.abc.1.sid; Path=/; HttpOnly")))
                }
                path == "/config.js" && request.headers["Cookie"] != null -> HttpResponse(200, "export default {\"userId\":\"$user\"};\n")
                else -> inner.send(request)
            }
        }
    }

    private lateinit var server: LoginServer

    private fun tick() = SampleTick(loggedIn = false, wrap = { inner -> LoginServer(inner).also { server = it } })

    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun signupLink() = s(R.string.login_no_account) + " " + s(R.string.login_signup)

    private fun request(url: String) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    /** The page went to [url]: what the page host is told by the web view. True when it did not load. */
    private fun AppStage.pageGoes(url: String): Boolean {
        val web = view(WebView::class.java) ?: error("no page host on the screen: ${all()}")
        val stopped = shadowOf(web).webViewClient.shouldOverrideUrlLoading(web, request(url))
        settle()
        return stopped
    }

    private fun login(tick: SampleTick, lang: String = "en", act: AppStage.() -> Unit) = appStage(tick, lang, content = { LoginScreen(fixedBase = base) }, act = act)

    @Before fun fresh() {
        nothingSaid()
        CookieManager.getInstance().removeAllCookies(null)
    }

    // ---------- what is offered ----------

    @Test fun `the links under the form are what this Tick offers`() {
        for (lang in listOf("en", "nl")) {
            val all = tick()
            login(all, lang) {
                assertTrue("all three: ${all()}", canClick(s(R.string.login_forgot)) && canClick(signupLink()) && canClick(s(R.string.nat_login_demo)))
                assertFalse(has(s(R.string.login_closed_signup)))
                assertTrue("the demo says where it opens", has(s(R.string.nat_opens_in_browser)))
                assertTrue(canClick(s(R.string.nat_use_key)))
            }
            val none = tick()
            server.hello = """{"app":"tick","signup":false,"forgot":false,"demo":false}"""
            login(none, lang) {
                assertFalse("a Tick of your own offers none of it: ${all()}", has(s(R.string.login_forgot)) || has(signupLink()) || has(s(R.string.nat_login_demo)))
                assertTrue("who to ask then: ${all()}", has(s(R.string.login_closed_signup)))
                assertTrue(canClick(s(R.string.nat_use_key)))
            }
            val some = tick()
            server.hello = """{"app":"tick","signup":false,"forgot":true,"demo":false}"""
            login(some, lang) {
                assertTrue(canClick(s(R.string.login_forgot)))
                assertFalse(has(signupLink()) || has(s(R.string.nat_login_demo)))
            }
        }
    }

    @Test fun `an older Tick does not say what it offers - the two links stay, to the browser`() {
        val old = tick()
        server.hello = """{"app":"tick"}"""
        login(old) {
            assertTrue(canClick(s(R.string.login_forgot)) && canClick(signupLink()))
            assertFalse(has(s(R.string.nat_login_demo)))
            click(signupLink())
            assertNull("no page host: the browser has it", view(WebView::class.java))
        }
    }

    @Test fun `the demo opens in the phone's browser, with nothing of the app in it`() {
        login(tick()) {
            click(s(R.string.nat_login_demo))
            val intent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals("$base/demo", intent.dataString)
            assertNull(intent.component)
            assertNull(intent.extras)
            assertNull("not in a page host", view(WebView::class.java))
        }
    }

    @Test fun `an empty password says so, nothing is asked of the Tick`() {
        for (lang in listOf("en", "nl")) login(tick(), lang) {
            // The e-mail may be empty: an administrator without an address, as in the web app.
            assertTrue("always there to tap: ${all()}", canClick(s(R.string.login_submit)))
            click(s(R.string.login_submit))
            assertTrue("${all()}", has(s(R.string.err_required, s(R.string.login_password))))
            assertFalse("login" in server.asked)
        }
    }

    // ---------- an administrator without an email address (a Tick from before the accounts) ----------

    private fun hello(emptyEmail: String?) = "{\"app\":\"tick\",\"signup\":false,\"forgot\":false,\"demo\":false" + (if (emptyEmail == null) "" else ",\"emptyEmail\":$emptyEmail") + "}"

    @Test fun `the hint about the empty email address is there when the Tick says so, and only then`() {
        for (lang in listOf("en", "nl")) for ((value, shown) in listOf("true" to true, "false" to false, null to false, "\"true\"" to false, "1" to false)) {
            val tick = tick()
            server.hello = hello(value)
            login(tick, lang) {
                assertTrue("the answer is there: ${all()}", has(s(R.string.login_closed_signup)))
                assertEquals("$lang, emptyEmail = $value: ${all()}", shown, has(s(R.string.login_empty_email_hint)))
                if (shown) {
                    val hint = spot(s(R.string.login_empty_email_hint))
                    assertTrue("under the button", hint.top >= spot(s(R.string.login_submit)).bottom)
                    assertTrue("above the rest", hint.bottom <= spot(s(R.string.login_closed_signup)).top)
                    // The key asks for no email address.
                    click(s(R.string.nat_use_key))
                    assertFalse(has(s(R.string.login_empty_email_hint)))
                }
            }
        }
    }

    @Test fun `with the email field left empty the login goes to the Tick, which lets the administrator in`() {
        val tick = tick()
        server.hello = hello("true")
        server.user = "u1"
        login(tick) {
            type(s(R.string.login_password), "secret")
            click(s(R.string.login_submit))
            until("logged in") { tick.repo.account.value is AccountState.LoggedIn }
            assertEquals(listOf<String?>("{\"email\":\"\",\"password\":\"secret\"}"), server.typed)
        }
    }

    @Test fun `the hint of one Tick is not there for another, also when that one cannot be reached`() {
        val hint = s(R.string.login_empty_email_hint)
        starts(base) {
            server.hello = hello("true")
            server.elsewhere = null
            turn(891)
            until("the first Tick has it") { has(hint) }
            goTo("other.example.com")
            assertTrue("${all()}", has(s(R.string.nat_address_unreachable, "other.example.com")))
            assertFalse("${all()}", has(hint))
            turn(411)
            assertFalse("${all()}", has(hint))
            server.elsewhere = hello(null)
            click(s(R.string.nat_continue))
            until("the second Tick") { has(s(R.string.login_password)) && has("other.example.com") }
            assertFalse("${all()}", has(hint))
            // And the first one again.
            goTo("tick.example.com")
            until("back on the first") { has(hint) }
        }
    }

    /** The answer of the first Tick takes long; by then the person is at another one. */
    @Test fun `a late answer of the first Tick does not count for the second`() {
        starts(base) { tick ->
            server.hello = hello("true")
            server.elsewhere = hello("false")
            val gate = tick.slow { it.url == "$base/api/hello" }
            turn(891)
            gate.arrived()
            goTo("other.example.com")
            until("the second Tick") { has(s(R.string.login_password)) && has("other.example.com") }
            gate.release()
            settle()
            assertTrue("${all()}", has(s(R.string.login_closed_signup)))
            assertFalse("${all()}", has(s(R.string.login_empty_email_hint)))
        }
    }

    // ---------- a build that starts on an address, and may go to another (the Google Play app) ----------

    private val start = "https://start.example.com"

    /** Nobody is logged in; the phone knows [last]: the address used last, or the one the build starts on. */
    private fun starts(last: String, fixed: String = "", lang: String = "en", act: AppStage.(SampleTick) -> Unit) {
        val tick = SampleTick(lang, loggedIn = false, lastBase = last, wrap = { inner -> LoginServer(inner).also { server = it } })
        appStage(tick, lang, content = { LoginScreen(fixedBase = fixed, startBase = start) }) { act(tick) }
    }

    private fun AppStage.goTo(address: String) {
        click(s(R.string.nat_other_address))
        type(s(R.string.set_address), address)
        click(s(R.string.nat_continue))
    }

    @Test fun `it starts on its own address, leads to another, and back`() {
        for (lang in listOf("en", "nl")) starts(start, lang = lang) { tick ->
            assertTrue("no address is asked first: ${all()}", has(s(R.string.login_password)) && has("start.example.com"))
            goTo("tick.example.com")
            assertTrue("${all()}", has(s(R.string.login_password)) && has("tick.example.com"))
            assertEquals(AccountState.LoggedOut(base), tick.repo.account.value)
            // The page of a forgotten password is that of the address that was typed.
            click(s(R.string.login_forgot))
            assertEquals("$base/forgot?app=native&theme=light", shadowOf(view(WebView::class.java)).lastLoadedUrl)
            back()
            click(s(R.string.nat_other_address))
            click("start.example.com")
            assertTrue("back on the first: ${all()}", has(s(R.string.login_password)) && has("start.example.com") && !has("tick.example.com"))
            assertEquals(AccountState.LoggedOut(start), tick.repo.account.value)
        }
    }

    @Test fun `back goes from the address and from the key to the password, and only from there out of the app`() {
        starts(start) { tick ->
            for (step in listOf(R.string.nat_other_address, R.string.nat_use_key)) {
                click(s(step))
                assertFalse("${all()}", has(s(R.string.login_password)))
                back()
                assertFalse("still in the app", left)
                assertTrue("${all()}", has(s(R.string.login_password)) && has("start.example.com"))
            }
            assertEquals("nothing changed", AccountState.LoggedOut(start), tick.repo.account.value)
            back()
            assertTrue("from the password back leaves", left)
        }
        val none = tick()
        appStage(none, "en", content = { LoginScreen(fixedBase = "") }) {
            assertTrue("${all()}", has(s(R.string.set_address)))
            back()
            assertTrue("no address yet, so nothing to go back to", left)
        }
    }

    @Test fun `it starts with the address used last, also after logging out`() {
        starts(base) { assertTrue("${all()}", has(s(R.string.login_password)) && has("tick.example.com")) }
        val tick = SampleTick("en", wrap = { inner -> LoginServer(inner).also { server = it } })
        assertTrue(runBlocking { tick.repo.logout(agreed = 0) })
        appStage(tick, "en", content = { LoginScreen(fixedBase = "", startBase = start) }) { assertTrue("${all()}", has(s(R.string.login_password)) && has("tick.example.com")) }
    }

    @Test fun `another address is taken over https only`() {
        starts(start) { tick ->
            goTo("http://tick.example.com")
            assertTrue("${all()}", has(s(R.string.nat_address_invalid)))
            assertEquals("nothing changed", AccountState.LoggedOut(start), tick.repo.account.value)
        }
    }

    @Test fun `a build that is fixed on its address stays there`() {
        assertEquals("a build of your own", start, BuildAddress.fixed(start, anyHost = false))
        assertEquals("the Google Play app", "", BuildAddress.fixed(start, anyHost = true))
        assertEquals("this build", BuildConfig.PLAY_STORE || BuildConfig.TICK_BASE.isEmpty(), BuildConfig.ANY_HOST)
        starts(start, fixed = start) {
            assertTrue("${all()}", has(s(R.string.login_password)))
            assertFalse(has(s(R.string.nat_other_address)))
        }
    }

    /** The server ended the login while a change was not sent. Even the same user id is somebody else on another Tick. */
    @Test fun `a login on another address asks about what was not sent, and going back to the first one keeps it`() {
        for (lang in listOf("en", "nl")) {
            val tick = SampleTick(lang, wrap = { inner -> LoginServer(inner).also { server = it } })
            tick.server.offline = true
            runBlocking { tick.repo.addTask("Buy stamps for the cards") }
            tick.server.offline = false
            server.revoked = true
            runBlocking { tick.repo.refresh() }
            server.revoked = false
            server.user = "u1"
            appStage(tick, lang, dialogs = true, content = { LoginScreen(fixedBase = "", startBase = start) }) {
                goTo("start.example.com")
                assertEquals("nothing is lost by looking", 1, tick.unsent())
                fill()
                until("the question") { has(s(R.string.nat_lose_title)) }
                assertTrue("${all()}", has(s(R.string.nat_lose_other, s(R.string.nat_unsent_changes, "1"))))
                click(s(R.string.dialog_cancel))
                assertEquals(1, tick.unsent())
                assertEquals(AccountState.LoggedOut(start), tick.repo.account.value)
                goTo("tick.example.com")
                fill()
                until("logged in") { tick.repo.account.value == AccountState.LoggedIn(base, "u1") }
                assertFalse("asked nothing: ${all()}", has(s(R.string.nat_lose_title)))
                assertTrue(runBlocking { tick.repo.openTasks.first() }.any { it.title == "Buy stamps for the cards" })
                assertEquals("and sent", 0, tick.unsent())
            }
        }
    }

    // ---------- logging in while something was not sent ----------

    /** "Log in again" of a phone with one change that was not sent, as [user]. */
    private fun again(user: String, lang: String, act: AppStage.(SampleTick) -> Unit) {
        val tick = SampleTick(lang, wrap = { inner -> LoginServer(inner).also { server = it } })
        tick.server.offline = true
        runBlocking { tick.repo.addTask("Buy stamps for the cards") }
        server.user = user
        appStage(tick, lang, dialogs = true, content = { LoginScreen(fixedBase = base) }) {
            type(s(R.string.login_email), "sam@example.com")
            type(s(R.string.login_password), "secret")
            tick.server.offline = false
            click(s(R.string.login_submit))
            act(tick)
        }
    }

    private fun SampleTick.unsent(): Int = runBlocking { repo.syncState.first().unsent }

    @Test fun `the same person logs in again and is asked nothing`() {
        again("u1", "en") { tick ->
            assertFalse("${all()}", has(s(R.string.nat_lose_title)))
            assertEquals(AccountState.LoggedIn(base, "u1"), tick.repo.account.value)
            assertEquals("the password is not kept", "", LoginDraft.secret)
            assertEquals("sent with the new key", 0, tick.unsent())
            assertTrue(runBlocking { tick.repo.openTasks.first() }.any { it.title == "Buy stamps for the cards" })
        }
    }

    @Test fun `somebody else is asked, with how many changes go, and can go back`() {
        for (lang in listOf("en", "nl")) {
            again("u2", lang) { tick ->
                assertTrue("asked: ${all()}", has(s(R.string.nat_lose_title)) && has(s(R.string.nat_lose_other, s(R.string.nat_unsent_changes, "1"))))
                assertEquals("nothing happened yet", 1, tick.unsent())
                tick.server.offline = true
                click(s(R.string.dialog_cancel))
                assertFalse(has(s(R.string.nat_lose_title)))
                assertEquals("the password is not kept", "", LoginDraft.secret)
                assertTrue("the form is there again", has(s(R.string.login_submit)))
                assertEquals("the session of the other person ended, no key was made", listOf("login", "logout"), server.asked)
                assertEquals(1, tick.unsent())
                assertEquals(AccountState.LoggedIn(base, "u1"), tick.repo.account.value)
            }
        }
    }

    @Test fun `somebody else who goes on is logged in, without those changes`() {
        again("u2", "en") { tick ->
            click(s(R.string.nat_lose_ok))
            assertEquals(AccountState.LoggedIn(base, "u2"), tick.repo.account.value)
            assertEquals(0, tick.unsent())
            assertFalse(runBlocking { tick.repo.openTasks.first() }.any { it.title == "Buy stamps for the cards" })
        }
    }

    @Test fun `a login the server ended says that the changes are kept`() {
        for (lang in listOf("en", "nl")) {
            val tick = SampleTick(lang, wrap = { inner -> LoginServer(inner).also { server = it } })
            tick.server.offline = true
            runBlocking { tick.repo.addTask("Buy stamps for the cards") }
            tick.server.offline = false
            server.revoked = true
            runBlocking { tick.repo.refresh() }
            assertTrue(tick.repo.account.value is AccountState.LoggedOut)
            appStage(tick, lang, content = { LoginScreen(fixedBase = base) }) { assertTrue("${all()}", has(s(R.string.nat_kept_note, s(R.string.nat_unsent_changes, "1")))) }
        }
    }

    /** The first person took a photo that was not sent, and then the server ended the login. */
    private fun photoAlone(lang: String, changes: Int = 0): SampleTick {
        val tick = SampleTick(lang, wrap = { inner -> LoginServer(inner).also { server = it } })
        val context = RuntimeEnvironment.getApplication()
        val kept = AttachHub.of(context, tick.repo).kept
        val mark = tick.repo.sessions.peek()!!
        kept.expect(mark, "shot", "passport")
        AttachPaths.camera(AttachPaths.root(context.cacheDir), "shot").also { it.parentFile!!.mkdirs() }.writeBytes(ByteArray(9))
        assertNotNull(kept.arrived(mark, "shot"))
        tick.server.offline = true
        runBlocking { repeat(changes) { tick.repo.addTask("Buy stamps for the cards") } }
        tick.server.offline = false
        server.revoked = true
        runBlocking { tick.repo.refresh() }
        assertTrue(tick.repo.account.value is AccountState.LoggedOut)
        server.revoked = false
        return tick
    }

    private fun AppStage.fill() {
        type(s(R.string.login_email), "sam@example.com")
        type(s(R.string.login_password), "secret")
        click(s(R.string.login_submit))
    }

    private fun photos(tick: SampleTick): Int = runBlocking { AttachHub.of(RuntimeEnvironment.getApplication(), tick.repo).kept.waiting() }

    /** With the photo as the only thing, and next to a change. The person who is asked reads how many, never what. */
    @Test fun `somebody else is asked about a photo that was not sent, and going back keeps it`() {
        for (lang in listOf("en", "nl")) for (changes in listOf(0, 1)) {
            val tick = photoAlone(lang, changes)
            val photo = if (lang == "nl") "foto's (1)" else "photos (1)"
            val what = if (changes == 0) photo else "${if (lang == "nl") "wijzigingen" else "changes"} (1), $photo"
            server.user = "u2"
            appStage(tick, lang, dialogs = true, content = { LoginScreen(fixedBase = base) }) {
                until("the note") { has(s(R.string.nat_kept_note, what)) }
                fill()
                until("the question") { has(s(R.string.nat_lose_title)) }
                assertTrue("${all()}", has(s(R.string.nat_lose_other, what)))
                assertFalse("no title of a task", all().any { "assport" in it || "aspoort" in it || "stamps" in it })
                click(s(R.string.dialog_cancel))
                until("the session ended") { "logout" in server.asked }
                assertFalse(has(s(R.string.nat_lose_title)))
                assertEquals(1, photos(tick))
                assertEquals(changes, tick.unsent())
                assertTrue(tick.repo.account.value is AccountState.LoggedOut)
                assertTrue("the note is there again", has(s(R.string.nat_kept_note, what)))
            }
            AttachHub.wipe(RuntimeEnvironment.getApplication())
        }
    }

    @Test fun `the same person finds the photo again, and is asked nothing`() {
        val tick = photoAlone("en")
        server.user = "u1"
        appStage(tick, "en", dialogs = true, content = { LoginScreen(fixedBase = base) }) {
            fill()
            until("logged in") { tick.repo.account.value == AccountState.LoggedIn(base, "u1") }
            assertFalse(has(s(R.string.nat_lose_title)))
            val kept = AttachHub.of(RuntimeEnvironment.getApplication(), tick.repo).kept
            runBlocking { kept.look(tick.repo.sessions.peek()!!) }
            assertEquals("passport", kept.state.value.single().task)
        }
    }

    @Test fun `an account that is made on the page of the Tick asks about the photo too`() {
        val tick = photoAlone("en")
        server.user = "u2"
        appStage(tick, "en", dialogs = true, content = { LoginScreen(fixedBase = base) }) {
            click(signupLink())
            CookieManager.getInstance().setCookie(base, session)
            pageGoes("$base/")
            until("the question") { has(s(R.string.nat_lose_other, "photos (1)")) }
            assertEquals(1, photos(tick))
        }
    }

    @Test fun `what was typed as password goes with the form`() {
        login(tick()) {
            type(s(R.string.login_password), "secret")
            assertEquals("secret", LoginDraft.secret)
            click(s(R.string.nat_use_key))
            assertEquals("", LoginDraft.secret)
            click(s(R.string.nat_use_password))
            type(s(R.string.login_password), "secret")
        }
        assertEquals("the screen is gone", "", LoginDraft.secret)
    }

    @Test fun `logged out while the Tick could not be told - the login screen says so`() {
        for (lang in listOf("en", "nl")) {
            val tick = SampleTick(lang)
            tick.server.offline = true
            assertTrue(runBlocking { tick.repo.logout(agreed = 0) })
            appStage(tick, lang, content = { LoginScreen(fixedBase = base) }) { assertTrue("${all()}", has(s(R.string.nat_key_left))) }
        }
    }

    // ---------- the phone is turned, or the screen left, while the Tick answers ----------

    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    /** A request of logging in to [path] (`/config.js` with a session: whose it is; the sync asks for that too, with its key). */
    private fun asks(path: String): (HttpRequest) -> Boolean = { it.url.endsWith(path) && (path != "/config.js" || it.headers["Cookie"] != null) }

    /** "Log in again" in the app itself, over the tasks, with one change that was not sent; the answer of [path] is held. */
    private fun slowly(user: String?, path: String, act: AppStage.(SampleTick, Gate, BackStack) -> Unit) {
        val tick = SampleTick("en", wrap = { inner -> LoginServer(inner).also { server = it } })
        tick.server.offline = true
        runBlocking { tick.repo.addTask("Buy stamps for the cards") }
        server.user = user
        val stack = BackStack(listOf(tasks, Screen.Destination(Dest.LOGIN, base)))
        appStage(tick, "en", dialogs = true, content = { ForLogin { Shell(tick.features, stack) } }) {
            type(s(R.string.login_email), "sam@example.com")
            type(s(R.string.login_password), "secret")
            tick.server.offline = false
            val gate = tick.slow(asks(path))
            click(s(R.string.login_submit))
            gate.arrived()
            act(tick, gate, stack)
        }
    }

    @Test fun `turned while logging in - the turned screen is busy, asks the question, and goes on`() {
        slowly("u2", "/config.js") { tick, gate, stack ->
            turn(891)
            assertFalse("still busy: ${all()}", canClick(s(R.string.login_submit)))
            assertTrue(has(s(R.string.nat_signing_in)))
            gate.release()
            until("the question on the turned screen") { has(s(R.string.nat_lose_title)) }
            assertEquals("asked for once", listOf("login"), server.asked)
            gate.hold = asks("/api/pair/redeem")
            click(s(R.string.nat_lose_ok))
            gate.arrived()
            turn(411)
            assertTrue("still busy: ${all()}", has(s(R.string.nat_signing_in)))
            gate.release()
            until("logged in, and back") { stack.screens == listOf<Screen>(tasks) }
            assertEquals(AccountState.LoggedIn(base, "u2"), tick.repo.account.value)
            assertNull(saidLast())
        }
    }

    @Test fun `turned while logging in - why it did not work stands on the turned screen, once`() {
        slowly(null, "/login") { tick, gate, _ ->
            turn(891)
            gate.release()
            until("why, on the turned screen") { has(s(R.string.err_login_failed)) }
            assertTrue("and it can be tried again", canClick(s(R.string.login_submit)))
            assertNull("not in a message as well", saidLast())
            assertEquals(AccountState.LoggedIn(base, "u1"), tick.repo.account.value)
        }
    }

    @Test fun `left while logging in - what went wrong is said in a message`() {
        slowly(null, "/login") { _, gate, stack ->
            back()
            assertEquals(listOf<Screen>(tasks), stack.screens)
            gate.release()
            until("the message") { saidLast() == s(R.string.err_login_failed) }
        }
    }

    @Test fun `left while somebody else logs in - it is called off, the changes stay, and that is said`() {
        slowly("u2", "/config.js") { tick, gate, stack ->
            back()
            gate.release()
            until("the message") { saidLast() == s(R.string.nat_lose_kept) }
            until("the session ends on the server") { server.asked.size == 2 }
            assertEquals("no key was made", listOf("login", "logout"), server.asked)
            assertEquals(AccountState.LoggedIn(base, "u1"), tick.repo.account.value)
            assertTrue(runBlocking { tick.repo.openTasks.first() }.any { it.title == "Buy stamps for the cards" })
            assertEquals(listOf<Screen>(tasks), stack.screens)
        }
    }

    @Test fun `left while the same person logs in - it is done, and what was opened since stays`() {
        slowly("u1", "/api/pair/redeem") { tick, gate, stack ->
            back()
            stack.push(Screen.Destination(Dest.SETTINGS))
            settle()
            gate.release()
            until("the new key is there") { tick.repo.appLogin.value }
            rest(700)
            assertEquals(listOf(tasks, Screen.Destination(Dest.SETTINGS)), stack.screens)
        }
    }

    @Test fun `turned while the address is looked up - the turned screen goes on with it`() {
        val tick = tick()
        appStage(tick, "en", content = { LoginScreen(fixedBase = "") }) {
            type(s(R.string.set_address), "tick.example.com")
            val gate = tick.slow(asks("/api/hello"))
            click(s(R.string.nat_continue))
            gate.arrived()
            turn(891)
            assertTrue("still looking: ${all()}", has(s(R.string.nat_checking)))
            gate.hold = { false }
            gate.release()
            until("the step after the address") { has(s(R.string.login_password)) }
            assertTrue(has("tick.example.com"))
        }
    }

    @Test fun `turned while a new account logs in - the turned screen says what to do`() {
        signup(prepare = { server.pair = { HttpResponse(401, """{"error":"no","key":"err.unauthorized","vars":{}}""") } }) { tick ->
            CookieManager.getInstance().setCookie("$base/", "$session; Path=/")
            val gate = tick.slow(asks("/api/pair"))
            pageGoes("$base/")
            gate.arrived()
            turn(891)
            assertTrue("still busy: ${all()}", has(s(R.string.nat_signing_in)))
            gate.release()
            until("what to do") { has(s(R.string.nat_signup_login)) }
            assertNull(saidLast())
        }
    }

    // ---------- a forgotten password ----------

    @Test fun `forgot password opens the Tick's page without a session, and coming back says what to do`() {
        for (lang in listOf("en", "nl")) {
            val tick = tick()
            login(tick, lang) {
                click(s(R.string.login_forgot))
                val web = view(WebView::class.java)
                assertNotNull("the page host: ${all()}", web)
                assertEquals("$base/forgot?app=native&theme=light", shadowOf(web).lastLoadedUrl)
                assertNull("no header that asks for a session, no one-time link", shadowOf(web).lastAdditionalHttpHeaders?.takeIf { it.isNotEmpty() })
                // The page's own link back to logging in closes it.
                assertTrue(pageGoes("$base/login"))
                assertNull(view(WebView::class.java))
                assertTrue("what comes next: ${all()}", has(s(R.string.nat_forgot_note)))
                assertEquals(emptyList<String>(), server.asked)
                assertTrue(tick.repo.account.value is AccountState.LoggedOut)
            }
        }
    }

    // ---------- making an account ----------

    private fun signup(lang: String = "en", prepare: () -> Unit = {}, act: AppStage.(SampleTick) -> Unit) {
        val tick = tick()
        prepare()
        login(tick, lang) {
            click(signupLink())
            assertEquals("$base/signup?app=native&theme=light", shadowOf(view(WebView::class.java)).lastLoadedUrl)
            act(tick)
        }
    }

    @Test fun `an account made on the page logs the app in with that page's session, once`() {
        for (lang in listOf("en", "nl")) {
            nothingSaid()
            signup(lang) { tick ->
                // The page made the account: the Tick gave it a session and sent it to the start page.
                CookieManager.getInstance().setCookie("$base/", "$session; Path=/; HttpOnly; Secure; SameSite=Lax")
                assertTrue("the start page itself is never loaded", pageGoes("$base/"))
                assertEquals(listOf("""pair {"app":true}""", "redeem", "logout"), server.asked)
                assertEquals("the session went to the pairing and the logout only", listOf(session, null, session), server.cookies)
                assertEquals(AccountState.LoggedIn(base, "u1"), tick.repo.account.value)
                assertTrue("this login opens web pages", tick.repo.appLogin.value)
                assertEquals(s(R.string.nat_signup_verify), saidLast())
                assertNull("nothing of the page stays on the phone", WebHost.sessionCookie(base))
            }
        }
    }

    @Test fun `on a Tick without mail the message does not ask to confirm an address`() {
        signup(prepare = { server.hello = """{"app":"tick","signup":true,"forgot":false,"demo":false}""" }) { tick ->
            CookieManager.getInstance().setCookie("$base/", "$session; Path=/")
            pageGoes("$base/?app=android&pair=1")
            assertEquals(AccountState.LoggedIn(base, "u1"), tick.repo.account.value)
            assertEquals(s(R.string.nat_signup_ready), saidLast())
        }
    }

    @Test fun `a session the Tick does not take leaves the form, with what to do`() {
        signup(prepare = { server.pair = { HttpResponse(401, """{"error":"no","key":"err.unauthorized","vars":{}}""") } }) { tick ->
            CookieManager.getInstance().setCookie("$base/", "$session; Path=/")
            pageGoes("$base/")
            assertEquals("asked once, and that session ended all the same", listOf("""pair {"app":true}""", "logout"), server.asked)
            assertTrue(tick.repo.account.value is AccountState.LoggedOut)
            assertNull(view(WebView::class.java))
            assertTrue("the form does the rest: ${all()}", has(s(R.string.nat_signup_login)) && has(s(R.string.login_submit)))
            assertNull(saidLast())
        }
    }

    @Test fun `a cookie from before the page opened is gone - arriving without a session is just closing`() {
        // Someone else's session left in the page host (it never is, but if): wiped before the page loads.
        signup(prepare = { CookieManager.getInstance().setCookie("$base/", "$session; Path=/") }) { tick ->
            assertNull("wiped before the page opened", WebHost.sessionCookie(base))
            pageGoes("$base/")
            assertEquals(emptyList<String>(), server.asked)
            assertTrue(tick.repo.account.value is AccountState.LoggedOut)
            assertNull(view(WebView::class.java))
            assertFalse(has(s(R.string.nat_signup_login)) || has(s(R.string.nat_forgot_note)))
        }
    }

    @Test fun `what is not a session cookie logs nobody in`() {
        for (cookie in listOf("tick_session=short", "other=1", "tick_session=has%20space and more than sixteen")) {
            signup { tick ->
                CookieManager.getInstance().setCookie("$base/", "$cookie; Path=/")
                pageGoes("$base/")
                assertEquals(cookie, emptyList<String>(), server.asked)
                assertTrue(tick.repo.account.value is AccountState.LoggedOut)
            }
        }
    }

    @Test fun `the page cannot leave the Tick's public pages, and closing changes nothing`() {
        signup { tick ->
            CookieManager.getInstance().setCookie("$base/", "$session; Path=/")
            // Other pages of the Tick, another site, another scheme: none loads, none logs in, the page stays.
            for (url in listOf("$base/admin", "$base/api/export", "$base/api/keys", "$base/demo", "$base/reset/abc", "intent://x#Intent;end", "javascript:alert(1)", "file:///data/x")) {
                assertTrue(url, pageGoes(url))
            }
            assertNotNull(view(WebView::class.java))
            assertEquals(emptyList<String>(), server.asked)
            assertNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
            // Another site goes to the browser; still nobody is logged in.
            assertTrue(pageGoes("https://evil.example/?next=$base/"))
            assertEquals("https://evil.example/?next=$base/", shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity.dataString)
            // A page that is allowed loads in the host.
            assertFalse(pageGoes("$base/privacy"))
            click(s(R.string.nat_web_close))
            assertNull(view(WebView::class.java))
            assertEquals(emptyList<String>(), server.asked)
            assertTrue(tick.repo.account.value is AccountState.LoggedOut)
            assertNull("closing wipes what the page left", WebHost.sessionCookie(base))
        }
    }

    @Test fun `back closes the page`() {
        signup { tick ->
            back()
            assertNull(view(WebView::class.java))
            assertTrue(canClick(signupLink()))
            assertTrue(tick.repo.account.value is AccountState.LoggedOut)
        }
    }
}
