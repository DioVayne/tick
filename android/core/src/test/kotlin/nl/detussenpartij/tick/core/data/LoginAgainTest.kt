package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.Aside
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncEngine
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

/**
 * Logging in while the phone still holds changes that were not sent: the same person keeps everything, whatever way
 * the login goes; nobody loses a change without having been asked.
 */
class LoginAgainTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    /** The four ways to log in, each on [base]; [as] on the server decides who that is. */
    private val ways: Map<String, suspend (TickRepository, String) -> LoginResult> = linkedMapOf(
        "password" to { repo, base -> repo.loginWithPassword(base, "sam@example.com", "secret") },
        "web session" to { repo, base -> repo.loginWithWebSession(base, "tick_session=abcdefghijklmnop.q") },
        "key" to { repo, base -> repo.loginWithKey(base, "tick_new") },
        "pairing code" to { repo, base -> repo.loginWithPairCode(base, "483920") },
    )

    /** The doors of the server for [user]: a login, a pairing code and the settings that say whose key it is. */
    private fun Rig.doors(user: String, redeemSays: String? = user) {
        server.intercept = door@{ r: HttpRequest ->
            val session = r.headers["Cookie"]?.startsWith("tick_session=") == true
            when (r.line()) {
                "POST /login" -> json("""{"ok":true}""", headers = mapOf("set-cookie" to listOf("tick_session=abcdefghijklmnop.q; Path=/; HttpOnly")))
                "POST /logout" -> json("""{"ok":true}""")
                "POST /api/pair" -> json("""{"code":"483920","app":true}""", 201)
                "POST /api/pair/redeem" -> {
                    server.token = "tick_new"
                    json("""{"key":"tick_new"${redeemSays?.let { ",\"user_id\":\"$it\"" }.orEmpty()},"kind":"app"}""", 201)
                }
                "GET /config.js" -> if (session || r.headers["Authorization"] == "Bearer tick_new") {
                    if (!session) server.token = "tick_new"
                    settings(user)
                } else null
                else -> null
            }
        }
    }

    private fun settings(user: String): HttpResponse = json("""export default {"timeZone":"Europe/Amsterdam","userId":"$user","userName":"Sam"};""")

    /** A phone with a task of the server, a change that waits, one that was set aside, and what the account keeps. */
    private suspend fun Rig.used(): Rig {
        server.put(task("a"))
        repo.refresh()
        // Changes the server keeps failing on: a connection does not send them away.
        server.offline = true
        repo.addTask("Waits")
        repo.addTask("Set aside")
        store.write { tx ->
            tx.updateOp(tx.ops().last().copy(aside = Aside(400, "err.x", "no", now)))
            tx.setMeta(Meta.DEVICE, "device-1")
            tx.setMeta(Meta.PUSH, "address")
        }
        server.offline = false
        return this
    }

    private suspend fun Rig.kept(way: String) {
        assertEquals("$way: the new key is on the phone", "tick_new", accounts.load()!!.token)
        assertTrue("$way: what waited was sent", server.tasks.values.any { it.text("title") == "Waits" })
        assertEquals("$way: what was set aside is still there", listOf("Set aside"), state().aside.map { it.title })
        assertEquals("$way: the numbers of the changes belong to the same phone", "device-1", store.read { it.meta(Meta.DEVICE) })
        assertEquals("$way: the push address is reported again", null, store.read { it.meta(Meta.PUSH) })
        assertTrue("$way: the tasks are there", "a" in titles() && "Waits" in titles())
    }

    @Test fun `the same person logs in again, by every way, and keeps what was not sent`() = runBlocking {
        for ((way, login) in ways) {
            val rig = Rig().used()
            rig.doors("u1")
            val push = rig.pushKeys.ofOrNew(rig.sessions.current()!!)!!
            val result = login(rig.repo, "https://tick.test")
            assertTrue("$way: $result", result is LoginResult.Ok)
            rig.kept(way)
            assertEquals("$way: the login goes on, and so do its keys for pushes", push, rig.pushKeyStore.held?.second)
        }
    }

    @Test fun `the address written in another way is the same Tick`() = runBlocking {
        for ((way, login) in ways) {
            val rig = Rig(Rig.ACCOUNT.copy(base = "https://Tick.test:443/")).also { it.accounts.setBase("https://Tick.test:443/") }
            rig.used()
            rig.doors("u1")
            assertTrue(login(rig.repo, "tick.TEST/") is LoginResult.Ok)
            rig.kept(way)
        }
    }

    @Test fun `a key the server no longer takes does not throw away what was not sent`() = runBlocking {
        val rig = Rig().used()
        rig.server.intercept = { refusal(401, "err.unauthorized") }
        rig.repo.refresh()
        assertEquals(null, rig.accounts.load())
        assertEquals("the tasks of the account are gone", emptyList<String>(), rig.titles())
        assertEquals("the changes are kept", 2, rig.store.read { it.ops() }.size)
        rig.doors("u1")
        assertTrue(rig.repo.loginWithPassword("https://tick.test", "sam@example.com", "secret") is LoginResult.Ok)
        rig.kept("after a revoked key")
    }

    // ---------- somebody else ----------

    private suspend fun Rig.untouched(why: String) {
        assertEquals("$why: the login is still the old one", Rig.ACCOUNT, accounts.load())
        assertEquals("$why: nothing was lost", listOf("Waits", "Set aside"), store.read { tx -> tx.ops().map { it.title } })
        assertTrue("$why: the tasks are there", "a" in titles())
    }

    @Test fun `another person is asked first, by every way, and can go back`() = runBlocking {
        for ((way, login) in ways) {
            val rig = Rig().used()
            rig.server.offline = false
            rig.doors("u2")
            assertEquals(way, LoginResult.WouldLose(2, sure = true), login(rig.repo, "https://tick.test"))
            rig.untouched(way)
            if (way == "password" || way == "web session") {
                assertFalse("$way: no key was made, so the old one still works", "POST /api/pair/redeem" in rig.transport.lines())
                assertFalse("$way: the session waits for the answer", "POST /logout" in rig.transport.lines())
            }
            rig.server.offline = true
            rig.repo.loginCancel()
            rig.untouched("$way, cancelled")
            rig.server.offline = false
            assertTrue("$way: nothing is left to go on with", rig.repo.loginAnyway(2) is LoginResult.Failed)
        }
    }

    /** Android stops the app while the question is there, or before the screen that has nobody left to ask called it off. */
    @Test fun `the app is stopped with the question open - the old login and its changes are there again`() = runBlocking {
        for ((way, login) in ways) {
            val rig = Rig().used()
            rig.server.offline = false
            rig.doors("u2")
            assertEquals(way, LoginResult.WouldLose(2, sure = true), login(rig.repo, "https://tick.test"))
            assertTrue(way, rig.repo.loginWaits)
            rig.server.offline = true
            // The next process has what was stored, and nothing else.
            val sessions = Sessions(rig.accounts)
            val engine = SyncEngine(rig.api, sessions, rig.store, clock = { rig.now }, io = Dispatchers.Unconfined)
            val next = TickRepository(sessions, rig.store, engine, Login(rig.api, "Test phone (Tick Next)"), scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), io = Dispatchers.Unconfined, clock = { rig.now })
            next.load()
            assertEquals(way, AccountState.LoggedIn("https://tick.test", "u1"), next.account.value)
            assertFalse("$way: there is no question to answer any more", next.loginWaits)
            assertTrue("$way: agreeing late loses nothing", next.loginAnyway(2) is LoginResult.Failed)
            rig.untouched("$way, stopped")
        }
    }

    @Test fun `going back ends the session that waited`() = runBlocking {
        val rig = Rig().used()
        rig.doors("u2")
        rig.repo.loginWithPassword("https://tick.test", "alex@example.com", "secret")
        rig.transport.clear()
        rig.repo.loginCancel()
        assertEquals("POST /logout", rig.transport.lines().first())
    }

    @Test fun `another person who agrees starts clean`() = runBlocking {
        for ((way, login) in ways) {
            val rig = Rig().used()
            rig.doors("u2")
            rig.pushKeys.ofOrNew(rig.sessions.current()!!)
            login(rig.repo, "https://tick.test")
            assertTrue("$way: nothing was agreed yet", rig.pushKeyStore.held != null)
            rig.server.tasks.clear()
            assertTrue(way, rig.repo.loginAnyway(2) is LoginResult.Ok)
            assertEquals(way, AccountState.LoggedIn("https://tick.test", "u2"), rig.repo.account.value)
            assertEquals(way, "tick_new", rig.accounts.load()!!.token)
            assertEquals("$way: pushes for the first person cannot be opened any more", null, rig.pushKeyStore.held)
            assertEquals(way, emptyList<String>(), rig.titles())
            assertEquals(way, 0, rig.state().unsent)
            assertEquals("$way: nothing of the first person went out with the new key", 0, rig.server.tasks.size)
        }
    }

    @Test fun `more changes than agreed to - asked again, nothing gone`() = runBlocking {
        for ((way, login) in ways) {
            val rig = Rig().used()
            rig.doors("u2")
            login(rig.repo, "https://tick.test")
            rig.server.offline = true
            rig.repo.addTask("One more")
            rig.server.offline = false
            assertEquals(way, LoginResult.WouldLose(3, sure = true), rig.repo.loginAnyway(2))
            assertEquals(way, 3, rig.store.read { it.ops() }.size)
            assertTrue(way, rig.repo.loginAnyway(3) is LoginResult.Ok)
        }
    }

    @Test fun `another Tick is another account, also with the same user id`() = runBlocking {
        val rig = Rig().used()
        rig.doors("u1")
        assertEquals(LoginResult.WouldLose(2, sure = true), rig.repo.loginWithPassword("https://other.test", "sam@example.com", "secret"))
        rig.untouched("another Tick")
    }

    @Test fun `nothing to lose, nothing to ask`() = runBlocking {
        for ((way, login) in ways) {
            val rig = Rig()
            rig.server.put(task("a"))
            rig.repo.refresh()
            rig.doors("u2")
            assertTrue(way, login(rig.repo, "https://tick.test") is LoginResult.Ok)
            assertEquals(way, "u2", rig.accounts.load()!!.userId)
        }
    }

    // ---------- what features keep on the phone ----------

    private val photos = Unsent(2, what = 7)

    /** With and without changes that were not sent, and while the login is still there or after the server ended it. */
    @Test fun `what features keep is asked about as changes are, by every way, and stays when the person goes back`() = runBlocking {
        for ((way, login) in ways) for (changes in listOf(0, 1)) for (ended in listOf(false, true)) {
            val how = "$way, $changes changes, ended $ended"
            val rig = Rig()
            rig.keeps = listOf(photos)
            rig.server.offline = true
            repeat(changes) { rig.repo.addTask("Waits") }
            rig.server.offline = false
            if (ended) {
                rig.server.token = "tick_gone"
                rig.repo.refresh()
                assertEquals(how, AccountState.LoggedOut("https://tick.test"), rig.repo.account.value)
                assertEquals("$how: told with nobody logged in", listOf(photos), rig.repo.unsentBesides())
            }
            rig.doors("u2")
            val question = LoginResult.WouldLose(changes, sure = true, listOf(photos))
            assertEquals(how, question, login(rig.repo, "https://tick.test"))
            assertEquals(how, question, rig.repo.loginQuestion)
            rig.server.offline = true
            rig.repo.loginCancel()
            assertEquals(how, null, rig.repo.loginQuestion)
            assertEquals("$how: kept", listOf(photos), rig.keeps)
            assertFalse("$how: nothing was thrown away", false in rig.wiped)
            rig.server.offline = false

            assertEquals(how, question, login(rig.repo, "https://tick.test"))
            rig.keeps = listOf(photos.copy(count = 3))
            assertEquals("$how: more than was agreed to", question.copy(besides = rig.keeps), rig.repo.loginAnyway(question.unsent, question.others))
            assertEquals(how, 3, rig.keeps.single().count)
            assertTrue(how, rig.repo.loginAnyway(question.unsent, 3) is LoginResult.Ok)
            assertEquals(how, emptyList<Unsent>(), rig.keeps)
            assertEquals(how, "u2", rig.accounts.load()!!.userId)
        }
    }

    @Test fun `the same person keeps what features keep, and is asked nothing`() = runBlocking {
        for ((way, login) in ways) for (ended in listOf(false, true)) {
            val rig = Rig()
            rig.repo.refresh()
            rig.keeps = listOf(photos)
            if (ended) {
                rig.server.token = "tick_gone"
                rig.repo.refresh()
            }
            rig.doors("u1")
            assertTrue("$way, ended $ended", login(rig.repo, "https://tick.test") is LoginResult.Ok)
            assertEquals("$way, ended $ended", listOf(photos), rig.keeps)
        }
    }

    // ---------- a login that does not say whose it is ----------

    @Test fun `an old login without a user id is asked whose it is before its key goes`() = runBlocking {
        for ((way, login) in ways) {
            val rig = Rig(Rig.ACCOUNT.copy(userId = ""))
            rig.server.offline = true
            rig.repo.addTask("Waits")
            rig.server.offline = false
            rig.doors("u1")
            assertTrue(way, login(rig.repo, "https://tick.test") is LoginResult.Ok)
            assertTrue("$way: sent after all", rig.server.tasks.values.any { it.text("title") == "Waits" })
        }
    }

    @Test fun `when nobody can say whose the changes are, the person is asked`() = runBlocking {
        for ((way, login) in ways) {
            val rig = Rig(Rig.ACCOUNT.copy(userId = ""))
            rig.server.offline = true
            rig.repo.addTask("Waits")
            rig.server.offline = false
            rig.server.token = "tick_gone" // the old key was taken away meanwhile
            rig.doors("u1")
            assertEquals(way, LoginResult.WouldLose(1, sure = false), login(rig.repo, "https://tick.test"))
            assertEquals(way, 1, rig.store.read { it.ops() }.size)
        }
    }

    @Test fun `a server that does not say with the key whose it is, is asked`() = runBlocking {
        val rig = Rig().used()
        rig.doors("u1", redeemSays = null)
        assertTrue(rig.repo.loginWithPairCode("https://tick.test", "483920") is LoginResult.Ok)
        assertEquals("u1", rig.accounts.load()!!.userId)
        rig.kept("no user id with the key")
    }

    @Test fun `the next login is there only when the store is really empty, and says so to who follows`() = runBlocking {
        for ((way, login) in ways) {
            // While the store empties, and until it has told so, a flow may still give the old tasks: no login may see that.
            val during = ArrayList<Any?>()
            lateinit var phone: Rig
            phone = Rig(wrap = { inner ->
                object : LocalStore by inner {
                    override suspend fun wipe(atMost: Int, owner: String?): Boolean {
                        during += phone.sessions.current()
                        return inner.wipe(atMost, owner).also { during += phone.sessions.current() }
                    }
                }
            })
            phone.server.put(task("a"))
            phone.repo.refresh()
            phone.doors("u2")
            assertTrue(way, login(phone.repo, "https://tick.test") is LoginResult.Ok)
            assertEquals("$way: nobody is logged in while the old data goes", listOf<Any?>(null, null), during)
            assertEquals(way, "u2", phone.sessions.current()?.userId)
        }
    }

    // ---------- the server ended the login ----------

    @Test fun `after a revoked key another person is asked too, and nobody sees the changes meanwhile`() = runBlocking {
        val rig = Rig().used()
        rig.server.token = "tick_gone"
        rig.repo.refresh()
        assertEquals(AccountState.LoggedOut("https://tick.test"), rig.repo.account.value)
        assertEquals(2, rig.state().unsent)
        assertEquals("nothing can be added to them", null, rig.repo.addTask("Nobody's"))
        rig.doors("u2")
        assertEquals(LoginResult.WouldLose(2, sure = true), rig.repo.loginWithKey("https://tick.test", "tick_new"))
        rig.repo.loginCancel()
        assertEquals(2, rig.state().unsent)
        rig.repo.loginWithKey("https://tick.test", "tick_new")
        assertTrue(rig.repo.loginAnyway(2) is LoginResult.Ok)
        assertEquals(0, rig.state().unsent)
        assertFalse(rig.server.tasks.values.any { it.text("title") == "Waits" })
    }

    @Test fun `a round that finds the old key gone while its successor is made, throws nothing away`() = runBlocking {
        val rig = Rig().used()
        rig.doors("u1")
        val doors = rig.server.intercept
        rig.server.intercept = { r ->
            val answer = doors(r)
            // The server ended the old key; the phone does not have the new one yet. A round runs in between.
            if (r.line() == "POST /api/pair/redeem") {
                rig.server.intercept = doors
                scope.launch { rig.engine.sync(Parts.ALL, byUser = true) }
            }
            answer
        }
        assertTrue(rig.repo.loginWithPassword("https://tick.test", "sam@example.com", "secret") is LoginResult.Ok)
        assertEquals(AccountState.LoggedIn("https://tick.test", "u1"), rig.repo.account.value)
        rig.kept("a round in between")
        assertEquals("never logged out in between", listOf(true, true), rig.accountEvents)
    }

    // ---------- logging out ----------

    @Test fun `logging out with more unsent than was said does nothing`() = runBlocking {
        val rig = Rig().used()
        rig.server.offline = true
        assertFalse(rig.repo.logout(agreed = 0))
        assertFalse("what was set aside counts too", rig.repo.logout(agreed = 1))
        rig.untouched("logout")
        assertTrue(rig.repo.logout(agreed = 2))
        assertEquals(null, rig.accounts.load())
        assertEquals(0, rig.state().unsent)
    }

    // ---------- whose the notifications of the browser are (docs/switch-over.md) ----------

    private val sams = "https://tick.test|u1"

    @Test fun `the same person with a new key keeps the notifications of the browser`() = runBlocking {
        for ((way, login) in ways) {
            val rig = Rig().used()
            rig.accounts.browser = sams
            rig.doors("u1")
            assertTrue(way, login(rig.repo, "https://tick.test") is LoginResult.Ok)
            assertEquals(way, sams, rig.accounts.browserOwner())
        }
    }

    @Test fun `a login of the old app without a user id - the browser's notifications go on once the server says whose it is`() = runBlocking {
        val rig = Rig(Rig.ACCOUNT.copy(userId = ""))
        rig.accounts.browser = "https://tick.test|"
        rig.server.intercept = { if (it.line() == "GET /config.js") settings("u1") else null }
        rig.repo.refresh()
        assertEquals("u1", rig.accounts.load()!!.userId)
        assertEquals(sams, rig.accounts.browserOwner())
        for ((way, login) in ways) {
            val phone = Rig(Rig.ACCOUNT.copy(userId = ""))
            phone.accounts.browser = "https://tick.test|"
            phone.doors("u1")
            val doors = phone.server.intercept
            phone.server.intercept = { if (it.line() == "GET /config.js" && it.headers["Authorization"] == "Bearer tick_test") settings("u1") else doors?.invoke(it) }
            assertTrue(way, login(phone.repo, "https://tick.test") is LoginResult.Ok)
            assertEquals(way, sams, phone.accounts.browserOwner())
        }
    }

    @Test fun `somebody else logs in, or nobody can say whether it is the same person - they are over`() = runBlocking {
        for ((way, login) in ways) {
            val rig = Rig().used()
            rig.accounts.browser = sams
            rig.doors("u2")
            login(rig.repo, "https://tick.test")
            assertEquals("$way: only asked", sams, rig.accounts.browserOwner())
            assertTrue(way, rig.repo.loginAnyway(2) is LoginResult.Ok)
            assertEquals(way, null, rig.accounts.browserOwner())

            val unknown = Rig(Rig.ACCOUNT.copy(userId = ""))
            unknown.accounts.browser = "https://tick.test|"
            unknown.server.token = "tick_gone"
            unknown.doors("u2")
            assertTrue(way, login(unknown.repo, "https://tick.test") is LoginResult.Ok)
            assertEquals(way, null, unknown.accounts.browserOwner())
        }
    }

    @Test fun `once logged out they are over for good, however that went and whoever logs in after it`() = runBlocking {
        val outs = linkedMapOf<String, suspend (Rig) -> Unit>(
            "logged out" to { it.repo.logout(agreed = 9) },
            "without a connection" to { it.server.offline = true; it.repo.logout(agreed = 9); it.server.offline = false },
            "ended by the server" to { it.server.intercept = { refusal(401, "err.unauthorized") }; it.repo.refresh() },
        )
        for ((how, out) in outs) {
            val rig = Rig().used()
            rig.accounts.browser = sams
            out(rig)
            assertEquals(how, null, rig.accounts.load())
            assertEquals(how, null, rig.accounts.browserOwner())
            rig.doors("u1")
            assertTrue(how, rig.repo.loginWithPassword("https://tick.test", "sam@example.com", "secret") is LoginResult.Ok)
            assertEquals("$how, and the same person again", null, rig.accounts.browserOwner())
        }
    }
}
