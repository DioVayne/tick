package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.testing.Gate
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Logging out, and what becomes of a key the phone no longer uses: it ends on its own server, and only there. */
class LogoutTest {
    private val end = "DELETE /api/keys/self"

    private fun HttpRequest.key() = headers["Authorization"]?.removePrefix("Bearer ")
    private fun Rig.ended() = transport.requests.filter { it.line() == end }.map { it.url.substringBefore("/api") to it.key() }

    private suspend fun Rig.out(keyLeft: Boolean) {
        assertEquals(null, accounts.load())
        assertEquals(AccountState.LoggedOut("https://tick.test", keyLeft), repo.account.value)
        assertEquals(emptyList<String>(), titles())
        assertEquals(0, store.read { it.ops() }.size)
        assertEquals("nothing says it is still registered", null, store.read { it.meta(Meta.PUSH) })
        assertFalse(repo.leaving.value)
    }

    @Test fun `logging out ends the key on the server, once`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a"))
        rig.repo.refresh()
        assertTrue(rig.repo.logout(agreed = 0))
        rig.out(keyLeft = false)
        assertEquals(listOf("https://tick.test" to "tick_test"), rig.ended())
        assertEquals(listOf(false), rig.wiped)
    }

    @Test fun `what waits is sent first, so nothing is lost`() = runBlocking {
        val rig = Rig()
        rig.server.offline = true
        rig.repo.addTask("Waits")
        rig.server.offline = false
        rig.transport.clear()
        assertTrue(rig.repo.logout(agreed = 0))
        assertTrue(rig.server.tasks.values.any { it.text("title") == "Waits" })
        assertEquals("the key ends last", end, rig.transport.lines().last())
        rig.out(keyLeft = false)
    }

    @Test fun `a key that was gone already counts as ended`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        rig.server.intercept = { if (it.line() == end) refusal(401, "err.unauthorized") else null }
        assertTrue(rig.repo.logout(agreed = 0))
        rig.out(keyLeft = false)
    }

    @Test fun `without a connection logging out works, and says the key is still there`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        rig.server.offline = true
        assertTrue(rig.repo.logout(agreed = 0))
        rig.out(keyLeft = true)
    }

    @Test fun `a server that cannot end it - no error, the push address goes the old way`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        rig.store.write { it.setMeta(Meta.PUSH, "address\nfcm") }
        rig.server.intercept = { if (it.line() == end) refusal(403, "err.forbidden") else null }
        assertTrue(rig.repo.logout(agreed = 0))
        assertTrue("DELETE /api/push/fcm" in rig.transport.lines())
        rig.out(keyLeft = true)
    }

    // ---------- the screen goes away ----------

    /** Does [work] on a screen that goes away while [gate] holds its request; the work itself goes on after that. */
    private suspend fun leaveDuring(gate: Gate, work: suspend () -> Unit) {
        val screen = CoroutineScope(Job() + Dispatchers.Default)
        val asked = screen.launch { work() }
        gate.await()
        asked.cancel()
        gate.open()
        withTimeout(10_000) { asked.join() }
    }

    @Test fun `the screen goes away during the request - logged out all the same`() = runBlocking {
        val rig = Rig(io = Dispatchers.IO)
        rig.server.put(task("a"))
        rig.repo.refresh()
        rig.store.write { it.setMeta(Meta.PUSH, "address\nfcm") }
        leaveDuring(Gate(rig) { it.line() == end }) { rig.repo.logout(agreed = 0) }
        withTimeout(10_000) { rig.repo.leaving.first { !it } }
        rig.out(keyLeft = false)
    }

    @Test fun `it says that it is busy`() = runBlocking {
        val rig = Rig(io = Dispatchers.IO)
        rig.repo.refresh()
        val gate = Gate(rig) { it.line() == end }
        val asked = async(Dispatchers.Default) { rig.repo.logout(agreed = 0) }
        gate.await()
        assertTrue(rig.repo.leaving.value)
        gate.open()
        assertTrue(asked.await())
        assertFalse(rig.repo.leaving.value)
    }

    @Test fun `a server that does not answer holds nobody up, and a late answer takes the note away`() = runBlocking {
        val rig = Rig(io = Dispatchers.IO)
        rig.repo.refresh()
        val gate = Gate(rig) { it.line() == end }
        val from = System.nanoTime()
        assertTrue(rig.repo.logout(agreed = 0))
        assertTrue((System.nanoTime() - from) / 1_000_000 < TickRepository.END_KEY_MS + 3_000)
        rig.out(keyLeft = true)
        gate.open()
        withTimeout(10_000) { rig.repo.account.first { it == AccountState.LoggedOut("https://tick.test", keyLeft = false) } }
        Unit
    }

    @Test fun `the screen goes away after the server took the login - logged in all the same`() = runBlocking {
        val rig = Rig(null, io = Dispatchers.IO)
        rig.doors()
        leaveDuring(Gate(rig) { it.line() == "POST /api/pair/redeem" }) { rig.repo.loginWithPassword("https://tick.test", "sam@example.com", "secret") }
        withTimeout(10_000) { while (rig.entered == 0) kotlinx.coroutines.yield() }
        assertEquals(AccountState.LoggedIn("https://tick.test", "u1"), rig.repo.account.value)
        assertEquals("tick_new", rig.accounts.load()!!.token)
        assertEquals(1, rig.entered)
    }

    @Test fun `nobody is there for the question - the login ends on the server, the phone keeps what it had`() = runBlocking {
        val rig = Rig(io = Dispatchers.IO)
        rig.server.offline = true
        rig.repo.addTask("Waits")
        rig.server.offline = false
        rig.doors(user = "u2", busy = true)
        leaveDuring(Gate(rig) { it.line() == "POST /login" }) { rig.repo.loginWithPassword("https://tick.test", "alex@example.com", "secret") }
        withTimeout(10_000) { while ("POST /logout" !in rig.transport.lines()) kotlinx.coroutines.yield() }
        assertEquals(Rig.ACCOUNT, rig.accounts.load())
        assertTrue(rig.repo.loginAnyway(1) is LoginResult.Failed)
    }

    // ---------- the key before this login ----------

    /** [busy]: the server takes no new tasks for now, so what waits keeps waiting. */
    private fun Rig.doors(user: String = "u1", busy: Boolean = false) {
        server.intercept = { r ->
            when (r.line()) {
                "POST /api/tasks" -> if (busy) refusal(503, "err.server") else null
                "POST /login" -> json("""{"ok":true}""", headers = mapOf("set-cookie" to listOf("tick_session=abcdefghijklmnop.q; Path=/")))
                "POST /logout" -> json("""{"ok":true}""")
                "POST /api/pair" -> json("""{"code":"483920","app":true}""", 201)
                "POST /api/pair/redeem" -> json("""{"key":"tick_new","user_id":"$user","kind":"app"}""", 201).also { server.token = "tick_new" }
                "GET /config.js" -> json("""export default {"timeZone":"Europe/Amsterdam","userId":"$user","userName":"Sam"};""")
                end -> json("""{"ok":true}""")
                else -> null
            }
        }
    }

    @Test fun `logging in to another Tick ends the old key there, after the new login`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        rig.doors()
        assertTrue(rig.repo.loginWithPassword("https://other.test", "sam@example.com", "secret") is LoginResult.Ok)
        assertEquals(listOf("https://tick.test" to "tick_test"), rig.ended())
        val lines = rig.transport.lines()
        assertTrue(lines.indexOf(end) > lines.indexOf("POST /api/pair/redeem"))
        for (r in rig.transport.requests) if (r.url.startsWith("https://other.test")) {
            assertFalse("the old key never goes to another server", r.key() == "tick_test" || "tick_test" in r.body.orEmpty())
        }
    }

    @Test fun `a login that does not work leaves the old key alone`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        rig.server.intercept = { if (it.line() == "POST /login") refusal(401, "err.login_failed") else null }
        assertTrue(rig.repo.loginWithPassword("https://other.test", "sam@example.com", "no") is LoginResult.Refused)
        assertEquals(emptyList<Any>(), rig.ended())
        assertEquals(Rig.ACCOUNT, rig.accounts.load())
    }

    @Test fun `the server ended the old key with the login - not said twice`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        rig.doors()
        assertTrue(rig.repo.loginWithPassword("https://tick.test", "sam@example.com", "secret") is LoginResult.Ok)
        assertTrue(rig.repo.loginWithPairCode("https://tick.test", "483920") is LoginResult.Ok)
        assertEquals(emptyList<Any>(), rig.ended())
    }

    @Test fun `another pasted key ends the old one, the same key again does not end itself`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        rig.doors()
        assertTrue(rig.repo.loginWithKey("https://tick.test", "tick_test") is LoginResult.Ok)
        assertEquals(emptyList<Any>(), rig.ended())
        assertTrue(rig.repo.loginWithKey("https://tick.test", "tick_new") is LoginResult.Ok)
        assertEquals(listOf("https://tick.test" to "tick_test"), rig.ended())
    }

    @Test fun `going back ends a key that was made for the login, never one that was pasted`() = runBlocking {
        for (pasted in listOf(false, true)) {
            val rig = Rig()
            rig.server.offline = true
            rig.repo.addTask("Waits")
            rig.server.offline = false
            rig.doors(user = "u2", busy = true)
            val asked = if (pasted) rig.repo.loginWithKey("https://other.test", "tick_new") else rig.repo.loginWithPairCode("https://other.test", "483920")
            assertEquals(LoginResult.WouldLose(1, sure = true), asked)
            rig.server.token = "tick_test" // on its own Tick the key of this phone still works
            rig.repo.loginCancel()
            assertEquals(if (pasted) emptyList() else listOf("https://other.test" to "tick_new"), rig.ended())
            assertEquals(Rig.ACCOUNT, rig.accounts.load())
        }
    }
}
