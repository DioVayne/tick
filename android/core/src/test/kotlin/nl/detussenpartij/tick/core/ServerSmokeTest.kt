package nl.detussenpartij.tick.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.AddressCheck
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.data.DoneSearch
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.Positions
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.data.TrashState
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.Auth
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.WebConfig
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.places.PlaceMapRequest
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.testing.JvmTransport
import nl.detussenpartij.tick.core.testing.SocketTransport
import nl.detussenpartij.tick.core.settings.AccountSettings
import nl.detussenpartij.tick.core.settings.Celebration
import nl.detussenpartij.tick.core.settings.DevicesAnswer
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.sync.LogicRepeatEngine
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.web.WebAddress
import nl.detussenpartij.tick.core.web.WebLink
import nl.detussenpartij.tick.core.web.WebTarget
import nl.detussenpartij.tick.logic.WeekStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The whole data layer against a real Tick server: the real HTTP transport, the real login, sync and outbox (only the
 * database is the one in memory, and PATCH goes over a plain socket: see `JvmTransport`). Skipped unless the
 * environment says where the server is:
 *
 * - `TICK_SMOKE_BASE`: the address, e.g. `http://127.0.0.1:8799` (a **local** `wrangler dev`; never a live Tick)
 * - `TICK_SMOKE_EMAIL`, `TICK_SMOKE_PASSWORD`: an account on it
 *
 * How to start such a server: "Data layer" under "Native app" in ARCHITECTURE.md. The first test logs in four times
 * and each of the others once; the server allows five logins a minute, so run the tests one at a time
 * (`--tests '*ServerSmokeTest*settings*'`) with a minute between them.
 */
class ServerSmokeTest {
    private val base = System.getenv("TICK_SMOKE_BASE").orEmpty()
    private val email = System.getenv("TICK_SMOKE_EMAIL").orEmpty()
    private val password = System.getenv("TICK_SMOKE_PASSWORD").orEmpty()

    // The app's transport; only PATCH takes a detour, because a desktop Java cannot send it (see JvmTransport).
    private val api = Api(JvmTransport())
    private val accounts = MemoryAccountStore()
    private val sessions = Sessions(accounts)
    private val store = MemoryStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engine = SyncEngine(api, sessions, store).also { it.repeatEngine = LogicRepeatEngine }
    private val repo = TickRepository(sessions, store, engine, Login(api, Login.deviceName("Smoke test")), scope)

    /** What the server itself says, asked with the key the login gave. */
    private fun server(path: String): List<JsonObject> {
        val res = api.call(accounts.load()!!.base, "GET", path, auth = Auth.Key(accounts.load()!!.token)) as ApiResult.Ok
        return res.array!!.map { it as JsonObject }
    }

    private fun onServer(path: String, id: String): JsonObject? = server(path).firstOrNull { it.text("id") == id }

    /** Waits until everything was sent and fetched; the round must have gone well and nothing may wait or be set aside. */
    private suspend fun settled(): SyncState {
        assertEquals(SyncResult.Ok, repo.refresh())
        val state = repo.syncState.first { !it.syncing }
        assertEquals("changes still waiting", 0, state.waiting)
        assertEquals("changes set aside: ${state.aside}", 0, state.aside.size)
        assertNull(state.errorKey)
        assertFalse(state.offline)
        return state
    }

    @Test fun `login, sync, add, tick, undo, edit, delete, restore, sync - checked on the server each time`(): Unit = runBlocking {
        assumeTrue("set TICK_SMOKE_BASE (and _EMAIL, _PASSWORD) to run this against a local server", base.isNotEmpty())
        try {
            // --- the address and the login ---
            val address = repo.checkAddress(base)
            assertTrue("not a Tick at $base: $address", address is AddressCheck.Ok)
            val origin = (address as AddressCheck.Ok).base

            val wrong = repo.loginWithPassword(origin, email, "$password-wrong")
            assertEquals("err.login_failed", (wrong as LoginResult.Refused).error.key)
            assertEquals(401, wrong.status)
            assertEquals(AccountState.LoggedOut(origin), repo.account.value)

            val login = repo.loginWithPassword(origin, email, password)
            assertTrue("login failed: $login", login is LoginResult.Ok)
            val account = (login as LoginResult.Ok).account
            assertTrue(account.token.startsWith("tick_"))
            assertTrue("the server says whose key it is", account.userId.isNotEmpty())
            assertEquals(AccountState.LoggedIn(origin, account.userId), repo.account.value)

            // --- the first sync: tasks, lists, the server's settings and its time zone ---
            val first = settled()
            assertNotNull(first.lastSync)
            val zoneOnServer = WebConfig.zone(WebConfig.parse((api.call(origin, "GET", "/config.js", auth = Auth.Key(account.token)) as ApiResult.Ok).body))
            assertNotNull("the server tells a key its time zone in /config.js", zoneOnServer)
            assertEquals(zoneOnServer, repo.timeZone.first())
            assertEquals("Inbox", repo.lists.first().first().name)

            // --- add ---
            val title = "Smoke ${System.currentTimeMillis()}"
            val id = repo.addTask(title, list = "Smoke list")!!
            assertEquals("shown at once", title, repo.openTasks.first().first { it.id == id }.title)
            settled()
            assertEquals(title, onServer("/api/tasks", id)!!.text("title"))
            assertEquals("Smoke list", onServer("/api/tasks", id)!!.text("list"))
            assertTrue(repo.lists.first().any { it.name == "Smoke list" && it.open >= 1 && it.id != null })

            // --- tick, and undo ---
            repo.setDone(id)
            settled()
            assertNull(onServer("/api/tasks", id))
            assertNotNull(onServer("/api/tasks?done=1&limit=50", id))
            assertTrue(repo.recentlyDone.first().any { it.id == id })
            repo.undoDone(id)
            settled()
            assertNotNull(onServer("/api/tasks", id))
            assertTrue(repo.openTasks.first().any { it.id == id })

            // --- edit ---
            repo.editTask(id) { put("title", "$title (edited)") }
            settled()
            assertEquals("$title (edited)", onServer("/api/tasks", id)!!.text("title"))

            // --- delete, and restore ---
            repo.deleteTask(id)
            settled()
            assertNull(onServer("/api/tasks", id))
            assertNotNull(onServer("/api/tasks?deleted=1", id))
            assertFalse(repo.openTasks.first().any { it.id == id })
            repo.restoreTask(id)
            settled()
            assertNotNull(onServer("/api/tasks", id))

            // --- a repeating task: the tick moves it on, the undo names that tick ---
            val tomorrow = Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MINUTES)
            val rid = repo.addTask("$title daily", remindAt = tomorrow, more = buildJsonObject { put("repeat", "FREQ=DAILY") })!!
            settled()
            val before = repo.task(rid)!!
            assertNotNull("the server started the rhythm", before.repeat)
            repo.setDone(rid)
            settled()
            val moved = repo.task(rid)!!
            assertFalse("a repeating task stays open", moved.done)
            assertTrue("it moved on: ${before.repeat} -> ${moved.repeat}", moved.remindAt!!.isAfter(before.remindAt))
            assertEquals(moved.repeat!!.at, onServer("/api/tasks", rid)!!["repeat"]!!.let { (it as JsonObject).text("at") })
            repo.undoDone(rid)
            settled()
            assertEquals("back on the time it had", before.repeat, repo.task(rid)!!.repeat)

            // --- sync again: the phone and the server agree ---
            settled()
            val local = repo.openTasks.first().first { it.id == id }
            assertEquals("$title (edited)", local.title)
            assertEquals(local.json, onServer("/api/tasks", id))

            // --- the session of the login is gone, others stay: two logins, one logout ---
            fun session(): Auth.Session {
                val res = api.call(origin, "POST", "/login", buildJsonObject { put("email", email); put("password", password) }) as ApiResult.Ok
                return Auth.Session(res.headers("set-cookie").firstNotNullOf(Login::sessionCookie))
            }
            val one = session()
            val two = session()
            assertTrue(api.call(origin, "GET", "/api/tasks", auth = one) is ApiResult.Ok)
            assertTrue(api.call(origin, "POST", "/logout", buildJsonObject { }, one) is ApiResult.Ok)
            assertTrue("the ended session no longer works", api.call(origin, "GET", "/api/tasks", auth = one) is ApiResult.Unauthorized)
            assertTrue("another session of the same person still works", api.call(origin, "GET", "/api/tasks", auth = two) is ApiResult.Ok)
            assertTrue("the key outlives the session it was made in", api.call(origin, "GET", "/api/tasks", auth = Auth.Key(account.token)) is ApiResult.Ok)
            api.call(origin, "POST", "/logout", buildJsonObject { }, two)

            // --- clean up and log out: that ends the key on the server too ---
            repo.deleteTask(id)
            repo.deleteTask(rid)
            settled()
            repo.logout(agreed = 99)
            assertEquals(AccountState.LoggedOut(origin), repo.account.value)
            assertTrue("the key of a login that was ended opens nothing", repo.loginWithKey(origin, account.token) is LoginResult.Refused)
        } finally {
            scope.cancel()
        }
    }

    /**
     * Milestone 2, part C: what the lists, the order, the pin, the trash and the search of done tasks do, each checked on
     * the server. Logs in once (the test above four times: the server allows five a minute).
     */
    @Test fun `lists, order, pin, search of done tasks and the trash - checked on the server each time`(): Unit = runBlocking {
        assumeTrue("set TICK_SMOKE_BASE (and _EMAIL, _PASSWORD) to run this against a local server", base.isNotEmpty())
        try {
            val origin = (repo.checkAddress(base) as AddressCheck.Ok).base
            val login = repo.loginWithPassword(origin, email, password)
            assertTrue("login failed: $login", login is LoginResult.Ok)
            settled()
            fun listsOnServer() = server("/api/lists").map { it.text("name") }
            suspend fun local(id: String) = repo.task(id)!!

            // --- a new, empty list: there at once, and on the server after the round ---
            val stamp = System.currentTimeMillis()
            val a = "Smoke A $stamp"
            val b = "Smoke B $stamp"
            assertEquals(a, repo.createList(" $a "))
            assertTrue("shown at once", repo.lists.first().any { it.name == a && it.open == 0 })
            settled()
            assertTrue(a in listsOnServer())
            assertTrue("still there after the fetch", repo.lists.first().any { it.name == a && it.id != null })

            // --- order and pin ---
            val one = repo.addTask("One $stamp", list = a)!!
            val two = repo.addTask("Two $stamp", list = a)!!
            val three = repo.addTask("Three $stamp", list = a)!!
            settled()
            val between = Positions.between(local(one).position, local(two).position)!!
            repo.setPosition(three, between)
            repo.setPinned(two, true)
            assertEquals("at once", between, local(three).position, 0.0)
            assertTrue(local(two).pinned)
            settled()
            assertEquals(between, onServer("/api/tasks", three)!!.number("position")!!, 0.0)
            assertEquals(true, onServer("/api/tasks", two)!!.flag("pinned"))
            assertEquals(between, local(three).position, 0.0)
            repo.setPinned(two, false)
            settled()
            assertEquals(false, onServer("/api/tasks", two)!!.flag("pinned"))

            // --- move a task to another list, rename a list, merge two lists ---
            assertEquals(b, repo.createList(b))
            assertTrue(repo.moveToList(one, b))
            assertEquals(b, local(one).list)
            settled()
            assertEquals(b, onServer("/api/tasks", one)!!.text("list"))
            val renamed = "$a renamed"
            assertEquals(renamed, repo.renameList(a, renamed))
            assertEquals("its tasks follow at once", renamed, local(two).list)
            settled()
            assertTrue(renamed in listsOnServer())
            assertFalse(a in listsOnServer())
            assertEquals(renamed, onServer("/api/tasks", two)!!.text("list"))
            assertEquals("a name that exists merges, in the spelling that was there", b, repo.renameList(renamed, b.uppercase()))
            settled()
            assertFalse(renamed in listsOnServer())
            assertEquals(listOf(b, b, b), listOf(one, two, three).map { onServer("/api/tasks", it)!!.text("list") })
            assertEquals(3, repo.lists.first().first { it.name == b }.open)

            // --- a list that is renamed elsewhere, before this phone knows: what is changed here goes by its id ---
            val elsewhere = "$b elsewhere"
            fun rename(from: String, to: String) = api.call(
                origin, "POST", "/api/lists/rename", buildJsonObject { put("from", from); put("to", to) }, Auth.Key(accounts.load()!!.token),
            ).let { assertTrue("$it", it is ApiResult.Ok) }
            rename(b, elsewhere)
            val four = repo.addTask("Four $stamp", list = b)!!
            settled()
            assertEquals("in the list it was meant for", elsewhere, onServer("/api/tasks", four)!!.text("list"))
            assertFalse("and no new list under the old name", b in listsOnServer())
            assertEquals(elsewhere, local(four).list)
            rename(elsewhere, b)
            settled()
            assertEquals(b, local(four).list)

            // --- a rhythm without a time: phone and server start it at the same moment ---
            repo.editTask(four) { put("repeat", "FREQ=DAILY") }
            val start = local(four).repeat!!.start
            settled()
            assertEquals("the start this phone chose", Instant.parse(start), Instant.parse(local(four).repeat!!.start))
            repo.deleteTask(four)
            settled()

            // --- search of done tasks, a page at a time ---
            repo.setDone(three)
            settled()
            val hit = repo.searchDone("three $stamp")
            assertEquals(listOf(three), (hit as DoneSearch.Page).tasks.map { it.id })
            assertFalse(hit.more)
            assertEquals(listOf(three), (repo.searchDone("$stamp", list = b) as DoneSearch.Page).tasks.map { it.id })
            assertEquals(emptyList<String>(), (repo.searchDone("$stamp", list = "Inbox") as DoneSearch.Page).tasks.map { it.id })
            assertEquals(emptyList<String>(), (repo.searchDone("$stamp", offset = 1) as DoneSearch.Page).tasks.map { it.id })

            // --- clear the done tasks of a list: to the trash ---
            assertEquals(Online.Ok(1), repo.clearDone(b, (repo.completedIn(b) as DoneSearch.Page).tasks.map { it.id }))
            assertNull(onServer("/api/tasks?done=1&limit=50", three))
            assertNotNull(onServer("/api/tasks?deleted=1", three))
            assertFalse("gone from the phone at once", repo.recentlyDone.first().any { it.id == three })
            assertEquals(Online.Ok(0), repo.clearDone(b, listOf(three)))

            // --- the trash: list, restore, delete for good, empty ---
            repo.deleteTask(two)
            settled()
            val trash = repo.loadTrash()
            assertEquals(TrashState.Status.OK, trash.status)
            assertTrue(trash.tasks.map { it.id }.containsAll(listOf(two, three)))
            assertTrue(repo.restoreFromTrash(two) is Online.Ok)
            assertFalse(repo.trash.value.tasks.any { it.id == two })
            assertTrue("back at once", repo.openTasks.first().any { it.id == two })
            settled() // a task this phone deleted itself goes back through the queue
            assertNotNull(onServer("/api/tasks", two))
            assertTrue(repo.purgeTask(three) is Online.Ok)
            assertNull(onServer("/api/tasks?deleted=1", three))
            assertFalse(repo.trash.value.tasks.any { it.id == three })

            // --- delete a list: its tasks to Inbox, or along to the trash ---
            assertTrue(repo.deleteList(b, withTasks = false))
            assertEquals("Inbox", local(one).list)
            settled()
            assertFalse(b in listsOnServer())
            assertEquals(listOf("Inbox", "Inbox"), listOf(one, two).map { onServer("/api/tasks", it)!!.text("list") })
            assertTrue(repo.moveToList(one, a))
            assertTrue(repo.moveToList(two, a))
            settled()
            assertTrue("a list comes into being with its first task", a in listsOnServer())
            assertTrue(repo.deleteList(a, withTasks = true))
            assertFalse("gone at once", repo.openTasks.first().any { it.id == one || it.id == two })
            settled()
            assertFalse(a in listsOnServer())
            assertNull(onServer("/api/tasks", one))
            assertNotNull(onServer("/api/tasks?deleted=1", one))
            assertNotNull(onServer("/api/tasks?deleted=1", two))
            val emptied = repo.emptyTrash(repo.loadTrash().tasks.map { it.id })
            assertTrue("emptied: $emptied", emptied is Online.Ok && emptied.count >= 2)
            assertEquals(emptyList<JsonObject>(), server("/api/tasks?deleted=1"))
            assertEquals(emptyList<String>(), repo.trash.value.tasks.map { it.id })

            settled()
            repo.logout(agreed = 99)
        } finally {
            scope.cancel()
        }
    }

    /**
     * Web pages in the app, from end to end: the login gives the key of the app itself, that key asks a one-time link,
     * a plain HTTP client opens the link as the page host does and gets a session of its own (the cookie and the
     * redirect to the page), that session opens what a key alone may not (the keys of the account), and it ends when
     * the key is removed.
     * Logs in once; the key it makes is removed again.
     */
    @Test fun `the app's key opens a web page - link, cookie, redirect, a session-only route, and the session ends with the key`(): Unit = runBlocking {
        assumeTrue("set TICK_SMOKE_BASE (and _EMAIL, _PASSWORD) to run this against a local server", base.isNotEmpty())
        // An own name for the key, so this run finds it back under Devices.
        val device = Login.deviceName("Smoke web ${System.currentTimeMillis()}")
        val accounts = MemoryAccountStore()
        val sessions = Sessions(accounts)
        val store = MemoryStore()
        val repo = TickRepository(sessions, store, SyncEngine(api, sessions, store), Login(api, device), scope)
        try {
            val origin = (repo.checkAddress(base) as AddressCheck.Ok).base
            val login = repo.loginWithPassword(origin, email, password)
            assertTrue("login failed: $login", login is LoginResult.Ok)
            val account = (login as LoginResult.Ok).account
            assertEquals("the server gave the key of the app itself", Account.KIND_APP, account.kind)
            val key = Auth.Key(account.token)
            assertEquals("the server says it can open its pages for the app", true, (api.call(origin, "GET", "/api/config", auth = key) as ApiResult.Ok).obj!!.flag("webLogin"))
            assertEquals("a key alone, also the app's, does not open the keys of the account", 403, (api.call(origin, "GET", "/api/keys", auth = key) as ApiResult.Refused).status)

            // --- the one-time link ---
            val path = WebAddress.landing("/?settings=account", dark = true)
            val link = repo.webLink(path)
            assertTrue("no link: $link", link is WebLink.Ok)
            val url = (link as WebLink.Ok).url
            assertTrue("a link of this Tick, as the server makes them", WebAddress.isLoginLink(origin, url))

            // A plain HTTP client: it follows no redirect and keeps no cookies, so every header is what the server sent.
            val plain = SocketTransport()
            val asTheApp = mapOf(WebAddress.APP_HEADER to WebAddress.APP_HEADER_VALUE)
            fun open(address: String, headers: Map<String, String>) = plain.send(HttpRequest("GET", address, headers))

            // --- opened as a link on some other page would be: the login page, no session, and the link is not used up ---
            for (headers in listOf(emptyMap(), asTheApp + ("Sec-Fetch-Site" to "cross-site"))) {
                val stranger = open(url, headers)
                assertEquals(302, stranger.status)
                assertEquals(listOf("/login"), stranger.headers("location"))
                assertEquals("no session for a stranger", emptyList<String>(), stranger.headers("set-cookie"))
            }

            // --- opened as the page host does: a session cookie and a redirect to the page that was asked ---
            val opened = open(url, asTheApp)
            assertEquals(302, opened.status)
            assertEquals("on to the page that was asked, on this Tick", listOf(path), opened.headers("location"))
            val setCookie = opened.headers("set-cookie").single()
            val cookie = Login.sessionCookie(setCookie)!!
            assertTrue("not readable by scripts", "HttpOnly" in setCookie)
            assertEquals("the link is never kept by a cache", listOf("no-store"), opened.headers("cache-control"))
            assertEquals("and never sent on to the next page", listOf("no-referrer"), opened.headers("referrer-policy"))

            // --- once: the same link again gives the login page ---
            val again = open(url, asTheApp)
            assertEquals(listOf("/login"), again.headers("location"))
            assertEquals(emptyList<String>(), again.headers("set-cookie"))

            // --- the session opens what the key could not, and the page knows it is inside the app ---
            val session = Auth.Session(cookie)
            assertTrue("the session opens the keys", api.call(origin, "GET", "/api/keys", auth = session) is ApiResult.Ok)
            assertTrue("and the settings", api.call(origin, "GET", "/api/settings", auth = session) is ApiResult.Ok)
            // The page itself, asked as a browser asks for a page.
            val asPage = mapOf("Cookie" to cookie, "Accept" to "text/html")
            assertEquals(200, open(origin + path, asPage).status)
            assertTrue("\"nativeSession\":true" in (api.call(origin, "GET", "/config.js", auth = session) as ApiResult.Ok).body)
            assertTrue("a browser's own session is not one of the app", "\"nativeSession\":true" !in (api.call(origin, "GET", "/config.js", auth = key) as ApiResult.Ok).body)
            assertEquals("the administrator's pages stay closed for a session of the app", 403, (api.call(origin, "GET", "/api/users", auth = session) as ApiResult.Refused).status)

            // --- logging out in a page ends that page's session only ---
            val other = Auth.Session(Login.sessionCookie(open((repo.webLink(path) as WebLink.Ok).url, asTheApp).headers("set-cookie").single())!!)
            assertTrue(api.call(origin, "GET", "/api/settings", auth = other) is ApiResult.Ok)
            assertTrue(api.call(origin, "POST", "/logout", buildJsonObject { }, other) is ApiResult.Ok)
            assertTrue("the page that logged out", api.call(origin, "GET", "/api/settings", auth = other) is ApiResult.Unauthorized)
            assertTrue("the other page still works", api.call(origin, "GET", "/api/settings", auth = session) is ApiResult.Ok)
            assertTrue("and so does the app's key", api.call(origin, "GET", "/api/tasks", auth = key) is ApiResult.Ok)

            // --- the key is removed (as "remove this device" does): its session is refused from then on ---
            val keys = ((api.call(origin, "GET", "/api/keys", auth = session) as ApiResult.Ok).obj!!["keys"] as JsonArray).map { it as JsonObject }
            val mine = keys.single { it.text("name") == device }
            assertEquals("to the keys screen it is a key like any other", "full", mine.text("kind"))
            assertTrue(api.call(origin, "DELETE", "/api/keys/${mine.text("id")}", auth = session) is ApiResult.Ok)
            assertTrue("the session ended with its key", api.call(origin, "GET", "/api/settings", auth = session) is ApiResult.Unauthorized)
            val refused = open(origin + path, asPage)
            assertEquals(302, refused.status)
            assertTrue("the page is sent to the login page, where the page host stops", WebAddress.target(origin, origin + refused.headers("location").single()) == WebTarget.LOGIN)
            assertTrue("the key itself is gone", api.call(origin, "GET", "/api/tasks", auth = key) is ApiResult.Unauthorized)
            assertEquals("and it gets no new link", WebLink.Failed, repo.webLink(path))
        } finally {
            scope.cancel()
        }
    }

    /**
     * Milestone 6, part A: the settings of the account, from end to end. The login gives the key of the app itself;
     * with it the app reads the settings and changes each of them, checked on the server and in what the rest of the
     * app reads. What is not the account's own (the language of the whole Tick, where the notifications go) stays
     * refused for that key, and a key of another kind gets nothing at all: the app then says "log in again".
     * Logs in once; what it changed is put back and the keys it made are removed.
     */
    @Test fun `the app's key reads and changes the settings of the account - each checked on the server, and no other key may`(): Unit = runBlocking {
        assumeTrue("set TICK_SMOKE_BASE (and _EMAIL, _PASSWORD) to run this against a local server", base.isNotEmpty())
        val device = Login.deviceName("Smoke settings ${System.currentTimeMillis()}")
        val accounts = MemoryAccountStore()
        val sessions = Sessions(accounts)
        val store = MemoryStore()
        val repo = TickRepository(sessions, store, SyncEngine(api, sessions, store), Login(api, device), scope)
        try {
            val origin = (repo.checkAddress(base) as AddressCheck.Ok).base
            val login = repo.loginWithPassword(origin, email, password)
            assertTrue("login failed: $login", login is LoginResult.Ok)
            val account = (login as LoginResult.Ok).account
            assertEquals("the server gave the key of the app itself", Account.KIND_APP, account.kind)
            val key = Auth.Key(account.token)
            fun onServer(auth: Auth = key): JsonObject = (api.call(origin, "GET", "/api/settings", auth = auth) as ApiResult.Ok).obj!!
            fun refusal(res: ApiResult): String = (res as ApiResult.Refused).let { "${it.status} ${it.error.key}" }

            // --- the server says it takes settings from the app, and the app may change them with this login ---
            assertEquals(SyncResult.Ok, repo.refresh())
            assertEquals(true, (api.call(origin, "GET", "/api/config", auth = key) as ApiResult.Ok).obj!!.flag("appSettings"))
            assertEquals(SettingsAccess.OK, repo.settings.access.first())
            assertTrue(repo.settings.load() is Online.Ok)
            assertTrue(repo.settings.reachable.value)
            val before = repo.settings.prefs.first()
            val start = onServer()
            assertEquals("the phone shows what the server has", start.text("timeZone"), before.timeZone)
            assertEquals(start.text("weekStart"), before.weekStart.key)

            // --- week start and the time of a date without a time: on the server, and in what the pickers read, at once ---
            val week = if (before.weekStart == WeekStart.MON) WeekStart.SUN else WeekStart.MON
            assertTrue(repo.settings.setWeekStart(week) is Online.Ok)
            assertEquals(week.key, onServer().text("weekStart"))
            assertEquals(week, repo.dayPrefs.first().weekStart)
            assertEquals(week, repo.review.settings.first().weekStart)
            assertEquals(week, repo.settings.prefs.first().weekStart)
            val time = if (before.reminderTime == LocalTime.of(7, 35)) LocalTime.of(8, 20) else LocalTime.of(7, 35)
            assertTrue(repo.settings.setReminderTime(time) is Online.Ok)
            assertEquals(AccountSettings.hhmm(time), onServer().text("reminderTime"))
            assertEquals(time, repo.dayPrefs.first().defaultTime)

            // --- the day reset and the reminder of overdue tasks (off, and on at a time) ---
            val reset = if (before.dayReset == LocalTime.of(5, 0)) LocalTime.of(6, 0) else LocalTime.of(5, 0)
            assertTrue(repo.settings.setDayReset(reset) is Online.Ok)
            assertEquals(AccountSettings.hhmm(reset), onServer().text("dayReset"))
            assertEquals(reset, repo.settings.prefs.first().dayReset)
            assertTrue(repo.settings.setOverdueTime(null) is Online.Ok)
            assertEquals("off is null on the server", JsonNull, onServer()["overdueTime"])
            assertNull(repo.settings.prefs.first().overdueTime)
            assertTrue(repo.settings.setOverdueTime(LocalTime.of(18, 45)) is Online.Ok)
            assertEquals("18:45", onServer().text("overdueTime"))
            assertEquals(LocalTime.of(18, 45), repo.settings.prefs.first().overdueTime)

            // --- another time zone: the phone counts in it at once ---
            val zone = if (before.timeZone == "Asia/Tokyo") "America/New_York" else "Asia/Tokyo"
            assertTrue(repo.settings.setTimeZone(zone) is Online.Ok)
            assertEquals(zone, onServer().text("timeZone"))
            assertEquals(ZoneId.of(zone), repo.timeZone.first())
            assertEquals(zone, repo.settings.prefs.first().timeZone)

            // --- Tidy up's days and the Calendar's "doesn't count as busy" go through the same door ---
            val days = repo.review.settings.first().review
            assertTrue(repo.review.saveDays(newDays = days.newDays + 1, seenDays = days.seenDays + 1) is Online.Ok)
            assertEquals((days.newDays + 1).toDouble(), onServer().number("reviewNewDays")!!, 0.0)
            assertEquals(days.seenDays + 1, repo.review.settings.first().review.seenDays)
            val busy = "Smoke lunch ${System.currentTimeMillis()}"
            val marked = repo.calendars.setFree(busy, true)
            assertTrue("mark as free: $marked", marked is Online.Ok)
            assertTrue(repo.calendars.setFree(busy, false) is Online.Ok)

            // --- the devices of the account: this phone is on the list, marked as the one that asked ---
            val devices = repo.devices.load()
            assertTrue("no list: $devices", devices is DevicesAnswer.Ok)
            assertEquals("this phone, and only this one, is marked", listOf(device), (devices as DevicesAnswer.Ok).phones.filter { it.current }.map { it.name })

            // --- what is not the account's own stays refused for the key, and it never hears where the webhook goes ---
            fun patch(auth: Auth, body: JsonObject) = api.call(origin, "PATCH", "/api/settings", body, auth)
            assertEquals("403 err.forbidden", refusal(patch(key, buildJsonObject { put("defaultLocale", "en") })))
            assertEquals("403 err.forbidden", refusal(patch(key, buildJsonObject { put("fallbackWebhook", "https://example.test/hook") })))
            assertEquals("nothing of a refused change is kept", zone, onServer().text("timeZone"))
            assertEquals(JsonNull, onServer()["fallbackWebhook"])
            for (path in listOf("/api/keys", "/api/account", "/api/export")) assertEquals(path, "403 err.forbidden", refusal(api.call(origin, "GET", path, auth = key)))
            assertEquals("403 err.forbidden", refusal(api.call(origin, "POST", "/api/settings/webhook-test", buildJsonObject { }, key)))

            // --- a key of another kind (made in the web page of the app) gets none of it ---
            val plain = SocketTransport()
            val link = (repo.webLink(WebAddress.landing("/?settings=account", dark = false)) as WebLink.Ok).url
            val cookie = plain.send(HttpRequest("GET", link, mapOf(WebAddress.APP_HEADER to WebAddress.APP_HEADER_VALUE))).headers("set-cookie").single()
            val session = Auth.Session(Login.sessionCookie(cookie)!!)
            val made = (api.call(origin, "POST", "/api/keys", buildJsonObject { put("name", "$device ordinary"); put("kind", "full"); put("password", password) }, session) as ApiResult.Ok).obj!!
            val ordinary = Auth.Key(made.text("key")!!)
            assertTrue("an ordinary key does what it always did", api.call(origin, "GET", "/api/tasks", auth = ordinary) is ApiResult.Ok)
            assertEquals("403 err.forbidden", refusal(api.call(origin, "GET", "/api/settings", auth = ordinary)))
            assertEquals("403 err.forbidden", refusal(patch(ordinary, buildJsonObject { put("weekStart", before.weekStart.key) })))
            assertEquals("403 err.forbidden", refusal(api.call(origin, "GET", "/api/devices", auth = ordinary)))
            assertEquals("403 err.forbidden", refusal(api.call(origin, "PUT", "/api/calendar/free", buildJsonObject { put("title", busy); put("free", true) }, ordinary)))
            assertEquals("nothing changed", week.key, onServer().text("weekStart"))

            // --- put back what was there, with the app's key ---
            assertTrue(repo.settings.setTimeZone(before.timeZone!!) is Online.Ok)
            assertTrue(repo.settings.setWeekStart(before.weekStart) is Online.Ok)
            assertTrue(repo.settings.setReminderTime(before.reminderTime) is Online.Ok)
            assertTrue(repo.settings.setDayReset(before.dayReset) is Online.Ok)
            assertTrue(repo.settings.setOverdueTime(before.overdueTime) is Online.Ok)
            assertTrue(repo.review.saveDays(newDays = days.newDays, seenDays = days.seenDays) is Online.Ok)
            val after = onServer()
            for (name in listOf("timeZone", "weekStart", "reminderTime", "dayReset", "overdueTime", "reviewNewDays", "reviewSeenDays")) assertEquals(name, start[name], after[name])
            assertEquals(before, repo.settings.prefs.first())

            // --- the app logged in with the ordinary key (a pasted key): read-only, with "log in again" ---
            repo.logout(agreed = 99)
            assertTrue(repo.loginWithKey(origin, ordinary.token) is LoginResult.Ok)
            assertEquals(SyncResult.Ok, repo.refresh())
            assertEquals(SettingsAccess.NEEDS_LOGIN, repo.settings.access.first())
            assertEquals("the rows still show what the account has", before.weekStart, repo.settings.prefs.first().weekStart)
            assertEquals(Online.Refused("err.forbidden", null), (repo.settings.setWeekStart(week) as Online.Refused).copy(message = null))
            assertEquals(before.weekStart.key, onServer().text("weekStart"))
            repo.logout(agreed = 99)

            // --- clean up: the two keys this test made (the app's own last: its session ends with it) ---
            val keys = ((api.call(origin, "GET", "/api/keys", auth = session) as ApiResult.Ok).obj!!["keys"] as JsonArray).map { it as JsonObject }
            for (name in listOf("$device ordinary", device)) {
                assertTrue(api.call(origin, "DELETE", "/api/keys/${keys.single { it.text("name") == name }.text("id")}", auth = session) is ApiResult.Ok)
            }
            assertTrue("the app's key is gone", api.call(origin, "GET", "/api/tasks", auth = key) is ApiResult.Unauthorized)
        } finally {
            scope.cancel()
        }
    }

    /**
     * Only on a local server that was started with `--var OPEN_SIGNUP:true` (skipped otherwise). The account is made
     * as the Tick's own signup page makes it; from there on it is the app's own code.
     */
    @Test fun `an account made on the signup page becomes the app's key without a password, and the new pages open`(): Unit = runBlocking {
        assumeTrue("set TICK_SMOKE_BASE to run this against a local server", base.isNotEmpty())
        val device = Login.deviceName("Smoke signup ${System.currentTimeMillis()}")
        val accounts = MemoryAccountStore()
        val sessions = Sessions(accounts)
        val store = MemoryStore()
        val repo = TickRepository(sessions, store, SyncEngine(api, sessions, store), Login(api, device), scope)
        try {
            val found = repo.checkAddress(base) as AddressCheck.Ok
            val origin = found.base
            assumeTrue("this server has no open signup: start it with --var OPEN_SIGNUP:true", found.offers.signup)
            assertTrue("the server says what its login page offers", found.offers.known)
            assertEquals("asked again, the same answer", found.offers, repo.loginOffers(origin))

            // --- what the signup page does: one request, and the answer sets the session cookie ---
            val plain = SocketTransport()
            val stamp = System.currentTimeMillis()
            val made = plain.send(HttpRequest("POST", "$origin${WebAddress.SIGNUP_PATH}", mapOf("Content-Type" to "application/json"), buildJsonObject {
                put("name", "Sam")
                put("email", "smoke-$stamp@example.test")
                put("password", "Smoke-$stamp-${System.nanoTime()}")
            }.toString()))
            assertEquals("the account was made: ${made.body}", 201, made.status)
            // The page host's cookie store gives the cookie as `name=value`; the app reads it with its strict rule.
            val jar = made.headers("set-cookie").mapNotNull(Login::sessionCookie).joinToString("; ")
            val cookie = Login.webSessionCookie(jar)
            assertNotNull("a session cookie as the server really makes them passes the app's rule", cookie)

            // --- the app turns that session into its own key, and ends the session ---
            val login = repo.loginWithWebSession(origin, cookie!!)
            assertTrue("no key for the new account: $login", login is LoginResult.Ok)
            val account = (login as LoginResult.Ok).account
            assertEquals("the key of the app itself", Account.KIND_APP, account.kind)
            assertTrue(repo.account.first() is AccountState.LoggedIn)
            val key = Auth.Key(account.token)
            assertTrue("the key works", api.call(origin, "GET", "/api/tasks", auth = key) is ApiResult.Ok)
            assertTrue("the page's session was ended", api.call(origin, "GET", "/api/settings", auth = Auth.Session(cookie)) is ApiResult.Unauthorized)
            assertTrue("and it makes no second key", repo.loginWithWebSession(origin, cookie) !is LoginResult.Ok)
            assertTrue("the app is still logged in after that refusal", api.call(origin, "GET", "/api/tasks", auth = key) is ApiResult.Ok)

            // --- a block of Settings that became a web page, and the map: the link leads to exactly that page ---
            val asTheApp = mapOf(WebAddress.APP_HEADER to WebAddress.APP_HEADER_VALUE)
            val map = WebAddress.mapPath(PlaceMapRequest(Spot("Station", 52.370216, 4.895168, 500), exit = true, others = listOf(Spot("Work", 51.9, 4.5, 2000))))
            for (page in listOf("/?settings=calendar", map)) {
                val path = WebAddress.landing(page, dark = false)
                val link = repo.webLink(path)
                assertTrue("no link for $page: $link", link is WebLink.Ok)
                val opened = plain.send(HttpRequest("GET", (link as WebLink.Ok).url, asTheApp))
                assertEquals(302, opened.status)
                assertEquals("on to the page that was asked, unchanged", listOf(path), opened.headers("location"))
                val session = Login.sessionCookie(opened.headers("set-cookie").single())!!
                assertEquals(200, plain.send(HttpRequest("GET", origin + path, mapOf("Cookie" to session, "Accept" to "text/html"))).status)
                assertTrue("\"nativeSession\":true" in (api.call(origin, "GET", "/config.js", auth = Auth.Session(session)) as ApiResult.Ok).body)
            }
        } finally {
            scope.cancel()
        }
    }

    /**
     * Milestone 6, part D: what the account sets about the look of the app, from end to end. With the key of the app
     * itself the phone saves the celebration, driving mode, Tidy up and the day "What's new" was read; each is checked
     * on the server and in what the rest of the app reads. And a picture of the party comes from the server with that
     * same key, byte for byte the file of `public/feest` (a coin and a pixel animation), while a visitor without a key
     * gets none. Logs in once; what it changed is put back and the key it made stays behind as a device named
     * "Smoke look …" (a key cannot remove itself).
     */
    @Test fun `the app's key saves the party, driving mode, Tidy up and the news, and fetches a party picture - each checked on the server`(): Unit = runBlocking {
        assumeTrue("set TICK_SMOKE_BASE (and _EMAIL, _PASSWORD) to run this against a local server", base.isNotEmpty())
        val device = Login.deviceName("Smoke look ${System.currentTimeMillis()}")
        val accounts = MemoryAccountStore()
        val sessions = Sessions(accounts)
        val store = MemoryStore()
        val repo = TickRepository(sessions, store, SyncEngine(api, sessions, store), Login(api, device), scope)
        val folder = Files.createTempDirectory("tick-smoke-feest").toFile()
        try {
            val origin = (repo.checkAddress(base) as AddressCheck.Ok).base
            val login = repo.loginWithPassword(origin, email, password)
            assertTrue("login failed: $login", login is LoginResult.Ok)
            val account = (login as LoginResult.Ok).account
            assertEquals("the server gave the key of the app itself", Account.KIND_APP, account.kind)
            val key = Auth.Key(account.token)
            fun onServer(): JsonObject = (api.call(origin, "GET", "/api/settings", auth = key) as ApiResult.Ok).obj!!
            fun config(): JsonObject = WebConfig.parse((api.call(origin, "GET", "/config.js", auth = key) as ApiResult.Ok).body)!!
            fun patch(body: JsonObject) = api.call(origin, "PATCH", "/api/settings", body, key)

            assertEquals(SyncResult.Ok, repo.refresh())
            assertEquals(SettingsAccess.OK, repo.settings.access.first())
            val before = repo.settings.prefs.first()
            val start = onServer()
            assertEquals("the phone shows what the server has", start.text("celebration"), before.celebration.key)
            assertEquals(start.flag("driveMode"), before.driveMode)
            assertEquals(start.flag("tickmanager"), before.tickmanager)

            // --- the celebration: every choice, on the server, in /config.js and in what the party reads, at once ---
            for (kind in Celebration.entries.filter { it != before.celebration } + before.celebration) {
                assertTrue("$kind", repo.settings.setCelebration(kind) is Online.Ok)
                assertEquals(kind.key, onServer().text("celebration"))
                assertEquals(kind.key, config().text("celebration"))
                assertEquals(kind, repo.settings.prefs.first().celebration)
                assertEquals(kind.key, repo.celebration.first())
            }
            assertEquals("400 err.invalid_celebration", (patch(buildJsonObject { put("celebration", "fireworks") }) as ApiResult.Refused).let { "${it.status} ${it.error.key}" })
            assertEquals("a refused choice changes nothing", before.celebration.key, onServer().text("celebration"))

            // --- driving mode and Tidy up: the other way and back ---
            for (on in listOf(!before.driveMode, before.driveMode)) {
                assertTrue(repo.settings.setDriveMode(on) is Online.Ok)
                assertEquals(on, onServer().flag("driveMode"))
                assertEquals(on, config().flag("driveMode"))
                assertEquals(on, repo.settings.prefs.first().driveMode)
            }
            for (on in listOf(!before.tickmanager, before.tickmanager)) {
                assertTrue(repo.settings.setTickmanager(on) is Online.Ok)
                assertEquals(on, onServer().flag("tickmanager"))
                assertEquals(on, config().flag("tickmanager"))
                assertEquals(on, repo.settings.prefs.first().tickmanager)
            }

            // --- the day "What's new" was read: a newer day goes to the account, an older one is not even asked ---
            assertTrue(patch(buildJsonObject { put("newsSeen", "2026-01-01") }) is ApiResult.Ok)
            assertEquals(SyncResult.Ok, repo.refresh())
            assertEquals("2026-01-01", repo.settings.newsSeen.first())
            assertEquals(Online.Ok(1), repo.settings.setNewsSeen("2026-01-02"))
            assertEquals("2026-01-02", onServer().text("newsSeen"))
            assertEquals("2026-01-02", config().text("newsSeen"))
            assertEquals("2026-01-02", repo.settings.newsSeen.first())
            assertEquals(Online.Ok(0), repo.settings.setNewsSeen("2026-01-01"))
            assertEquals("2026-01-02", onServer().text("newsSeen"))
            // Back to what it was; an account that had no day yet keeps the one of this test (a day cannot be taken away).
            start.text("newsSeen")?.let { assertTrue(patch(buildJsonObject { put("newsSeen", it) }) is ApiResult.Ok) }

            // --- a picture of the party, with the app's key: the file of public/feest, byte for byte ---
            val feest = File("../../public/feest")
            val coinName = File(feest, "diertjes").list()!!.sorted().first { it.endsWith(".svg") }
            val coin = File(folder, coinName)
            assertTrue(coinName, repo.fetchFile("/feest/diertjes/$coinName", coin, 8000))
            assertTrue(coin.readBytes().contentEquals(File(feest, "diertjes/$coinName").readBytes()))
            assertTrue(coin.readText().startsWith("<svg"))
            val filmName = File(feest, "pixelpret").list()!!.sorted().first { it.endsWith(".gif") }
            val film = File(folder, filmName)
            assertTrue(filmName, repo.fetchFile("/feest/pixelpret/$filmName", film, 8000))
            assertTrue(film.readBytes().contentEquals(File(feest, "pixelpret/$filmName").readBytes()))
            assertEquals("GIF89a", String(film.readBytes().copyOf(6), Charsets.US_ASCII))
            // Only a path on the server itself; another address is not even asked.
            val other = File(folder, "other.svg")
            assertFalse(repo.fetchFile("//example.test/feest/diertjes/$coinName", other, 8000))
            assertFalse(repo.fetchFile("/feest/../api/settings", other, 8000))
            assertFalse(other.exists())
            // Without a key the server gives no picture: what comes back is not the file.
            val visitor = File(folder, "visitor.svg")
            val asked = api.download(origin, "/feest/diertjes/$coinName", visitor)
            assertTrue("a visitor got the picture: $asked", asked !is ApiResult.Ok || !visitor.readBytes().contentEquals(coin.readBytes()))

            // --- everything is as it was ---
            val after = onServer()
            for (name in listOf("celebration", "driveMode", "tickmanager")) assertEquals(name, start[name], after[name])
            assertEquals(before, repo.settings.prefs.first())
            repo.logout(agreed = 99)
        } finally {
            folder.deleteRecursively()
            scope.cancel()
        }
    }
}
