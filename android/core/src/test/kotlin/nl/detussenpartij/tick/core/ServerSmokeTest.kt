package nl.detussenpartij.tick.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.AddressCheck
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.Auth
import nl.detussenpartij.tick.core.net.WebConfig
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.testing.JvmTransport
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * The whole data layer against a real Tick server: the real HTTP transport, the real login, sync and outbox (only the
 * database is the one in memory, and PATCH goes over a plain socket: see `JvmTransport`). Skipped unless the
 * environment says where the server is:
 *
 * - `TICK_SMOKE_BASE`: the address, e.g. `http://127.0.0.1:8799` (a **local** `wrangler dev`; never a live Tick)
 * - `TICK_SMOKE_EMAIL`, `TICK_SMOKE_PASSWORD`: an account on it
 *
 * How to start such a server: "Data layer" under "Native app" in ARCHITECTURE.md. The test logs in four times; the
 * server allows five logins a minute, so wait a minute before running it again.
 */
class ServerSmokeTest {
    private val base = System.getenv("TICK_SMOKE_BASE").orEmpty()
    private val email = System.getenv("TICK_SMOKE_EMAIL").orEmpty()
    private val password = System.getenv("TICK_SMOKE_PASSWORD").orEmpty()

    // The app's transport; only PATCH takes a detour, because a desktop Java cannot send it (see JvmTransport).
    private val api = Api(JvmTransport())
    private val accounts = MemoryAccountStore()
    private val store = MemoryStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engine = SyncEngine(api, accounts, store)
    private val repo = TickRepository(accounts, store, engine, Login(api, Login.deviceName("Smoke test")), scope)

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

    @Test fun `login, sync, add, tick, undo, edit, delete, restore, sync - checked on the server each time`() = runBlocking {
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

            // --- the pasted-key way, with the key we have; then clean up and log out ---
            repo.deleteTask(id)
            repo.deleteTask(rid)
            settled()
            repo.logout()
            assertEquals(AccountState.LoggedOut(origin), repo.account.value)
            assertEquals(account, (repo.loginWithKey(origin, account.token) as LoginResult.Ok).account)
            settled()
            repo.logout()
        } finally {
            scope.cancel()
        }
    }
}
