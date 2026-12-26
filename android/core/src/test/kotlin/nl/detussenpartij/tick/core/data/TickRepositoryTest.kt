package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.WEEKLY
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.uuid
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * What the screens do through the repository. Tests about repeating tasks mirror `test/store.test.ts` ("store:
 * herhalende taken") and `test/store-volgorde.test.ts`; each names its counterpart.
 */
class TickRepositoryTest {
    private val weekly = buildJsonObject {
        put("rule", "FREQ=WEEKLY")
        put("start", "2030-01-07T09:00:00.000Z")
        put("at", "2030-01-07T09:00:00.000Z")
    }

    private fun repeating(id: String = "r") = task(id, "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to weekly)

    /** The server is not reachable in these tests: what is checked is the phone's own state and what waits in the outbox. */
    private fun offline(vararg tasks: kotlinx.serialization.json.JsonObject, repeat: Boolean = true) = Rig(repeat = if (repeat) WEEKLY else null).also { rig ->
        runBlocking {
            rig.store.write { tx -> tasks.forEach { tx.putTask(it.asTask()) } }
            rig.server.offline = true
        }
    }

    private suspend fun Rig.bodies() = store.read { it.ops() }.map { it.bodyJson }

    // ---------- account ----------

    @Test fun `the account state goes from loading to what is stored`() = runBlocking {
        val rig = Rig()
        assertEquals(AccountState.Loading, rig.repo.account.value)
        rig.repo.load()
        assertEquals(AccountState.LoggedIn("https://tick.test", "u1"), rig.repo.account.value)
        assertEquals(AccountState.LoggedOut(""), Rig(account = null).also { it.repo.load() }.repo.account.value)
    }

    @Test fun `logging out forgets the account's data and keeps the address`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a"))
        rig.repo.refresh()
        rig.server.offline = true
        rig.repo.addTask("Never sent")
        rig.repo.logout(agreed = 99)
        assertEquals(AccountState.LoggedOut("https://tick.test", keyLeft = true), rig.repo.account.value)
        assertNull(rig.accounts.load())
        assertEquals(emptyList<Task>(), rig.open())
        assertEquals(0, rig.state().waiting)
        assertEquals(ServerConfig.NONE, rig.repo.serverConfig.first())
        assertEquals(listOf(true, false), rig.accountEvents)
        // Logged out: changes do nothing.
        assertNull(rig.repo.addTask("Nobody's"))
        assertEquals(SyncResult.NoAccount, rig.repo.refresh())
    }

    /** The page that removed the account closes itself and asks for a round: the screen, and its scope, are gone at once. */
    @Test fun `a round goes on when the screen that asked for it is gone, and logs out when the key is`() = runBlocking {
        for (leave in listOf<suspend (Rig) -> Unit>({ it.repo.refresh() }, { it.repo.logout(agreed = 0) })) {
            val rig = Rig()
            rig.server.put(task("a"))
            rig.repo.refresh()
            assertEquals(listOf("a"), rig.titles())
            // This phone has a push address, so that logging out has something to ask the server too.
            rig.store.write { it.setMeta(Meta.PUSH, "x") }
            val screen = Job()
            rig.server.intercept = { screen.cancel(); refusal(401, "err.unauthorized") }
            CoroutineScope(screen + Dispatchers.Unconfined).launch { leave(rig) }.join()
            assertTrue(screen.isCancelled)
            assertEquals(AccountState.LoggedOut("https://tick.test"), rig.repo.account.value)
            assertNull(rig.accounts.load())
            assertEquals("nothing of the account stays on the phone", emptyList<Task>(), rig.open())
        }
    }

    @Test fun `logging in with a key stores the account, empties what was there and fills the phone`() = runBlocking {
        val rig = Rig(account = null)
        rig.store.write { it.putTask(task("left over").asTask()) }
        rig.server.put(task("a"))
        val result = rig.repo.loginWithKey("tick.test", "  tick_test ")
        assertEquals(Rig.ACCOUNT, (result as nl.detussenpartij.tick.core.account.LoginResult.Ok).account)
        assertEquals(Rig.ACCOUNT, rig.accounts.load())
        assertEquals(AccountState.LoggedIn("https://tick.test", "u1"), rig.repo.account.value)
        assertEquals(listOf("a"), rig.titles())
        assertEquals(listOf(true), rig.accountEvents)
    }

    /** As PairActivity and CacheWipe of the old app: the same person keeps the phone's data, another one starts clean. */
    @Test fun `a pairing code of the same account replaces the key and keeps what waits`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a"))
        rig.repo.refresh()
        rig.server.offline = true
        rig.repo.addTask("Not sent yet")
        rig.store.write { it.setMeta(nl.detussenpartij.tick.core.store.Meta.PUSH, "address\nfcm") }
        rig.server.offline = false
        var redeem = ""
        rig.server.intercept = { r ->
            if (r.line() != "POST /api/pair/redeem") null else {
                redeem = r.body.orEmpty()
                rig.server.token = "tick_second"
                json("""{"key":"tick_second","user_id":"u1"}""", 201)
            }
        }
        val result = rig.repo.loginWithPairCode("tick.test", "483920")
        assertEquals(Account("https://tick.test", "tick_second", "u1"), (result as nl.detussenpartij.tick.core.account.LoginResult.Ok).account)
        assertEquals("the old key goes along, so the server revokes it", """{"code":"483920","name":"Test phone (Tick Next)","old_key":"tick_test"}""", redeem)
        assertEquals("tick_second", rig.accounts.load()!!.token)
        assertEquals("nothing was thrown away, and what waited was sent with the new key", listOf("Not sent yet", "a"), rig.titles())
        assertEquals("Not sent yet", rig.server.tasks.values.first { it.text("id") != "a" }.text("title"))
        assertNull("the server dropped the push address with the old key: it is registered again", rig.store.read { it.meta(nl.detussenpartij.tick.core.store.Meta.PUSH) })
        assertEquals(AccountState.LoggedIn("https://tick.test", "u1"), rig.repo.account.value)
    }

    @Test fun `a pairing code of another account or another Tick starts clean, and a refused one changes nothing`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a"))
        rig.repo.refresh()
        rig.server.intercept = { r -> if (r.line() == "POST /api/pair/redeem") refusal(400, "err.invalid_pair_code") else null }
        assertTrue(rig.repo.loginWithPairCode("tick.test", "000000") is nl.detussenpartij.tick.core.account.LoginResult.Refused)
        assertEquals(Rig.ACCOUNT, rig.accounts.load())
        assertEquals(listOf("a"), rig.titles())

        // Another person on the same Tick.
        rig.server.offline = true
        rig.repo.addTask("Of the first person")
        rig.server.offline = false
        rig.server.intercept = { r ->
            if (r.line() != "POST /api/pair/redeem") null else {
                rig.server.token = "tick_other"
                rig.server.tasks.clear()
                json("""{"key":"tick_other","user_id":"u2"}""", 201)
            }
        }
        assertEquals("asked first: this loses a change", nl.detussenpartij.tick.core.account.LoginResult.WouldLose(1, sure = true), rig.repo.loginWithPairCode("https://tick.test", "483920"))
        rig.repo.loginAnyway(1)
        assertEquals("u2", rig.accounts.load()!!.userId)
        assertEquals(emptyList<String>(), rig.titles())
        assertEquals(0, rig.state().waiting)

        // Another Tick: the key of this one is not sent there.
        var redeem = ""
        rig.server.intercept = { r ->
            if (r.line() != "POST /api/pair/redeem") null else {
                redeem = r.url + " " + r.body.orEmpty()
                json("""{"key":"tick_other","user_id":"u2"}""", 201)
            }
        }
        rig.repo.loginWithPairCode("https://other.test", "111111")
        assertEquals("""https://other.test/api/pair/redeem {"code":"111111","name":"Test phone (Tick Next)"}""", redeem)
        assertEquals("https://other.test", rig.accounts.load()!!.base)
    }

    @Test fun `checking the address remembers it for the login screen`() = runBlocking {
        val rig = Rig(account = null)
        rig.repo.checkAddress("Tick.Test/")
        assertEquals(AccountState.LoggedOut("https://tick.test"), rig.repo.account.value)
        assertEquals("https://tick.test", rig.accounts.base())
    }

    // ---------- adding ----------

    /** Mirrors `createTop` / `addSubtask` in store.js: a new task on top, a new subtask below its siblings in the parent's list. */
    @Test fun `a new task goes on top, a new subtask at the bottom of its parent`() = runBlocking {
        val rig = offline(task("a", "position" to num(5_000_000), "list" to str("Home")), task("k1", "parent_id" to str("a"), "position" to num(7), "list" to str("Home")))
        val top = rig.repo.addTask("  Buy milk ", list = "Shop", remindAt = Instant.parse("2030-02-01T08:00:00Z"))!!
        val kid = rig.repo.addTask("Kid", parentId = "a")!!
        assertEquals(listOf("Buy milk", "k1", "Kid", "a"), rig.titles())
        val t = rig.repo.task(top)!!
        assertEquals(7 - TickRepository.STEP, t.position, 0.0)
        assertEquals("Shop", t.list)
        assertEquals(Instant.parse("2030-02-01T08:00:00Z"), t.remindAt)
        val k = rig.repo.task(kid)!!
        assertEquals("Home", k.list)
        assertEquals("a", k.parentId)
        assertEquals(7 + TickRepository.STEP, k.position, 0.0)

        val (create, sub) = rig.bodies()
        assertEquals("""{"id":"$top","title":"Buy milk","remind_at":"2030-02-01T08:00:00.000Z","list":"Shop"}""", create.toString())
        assertEquals("""{"id":"$kid","title":"Kid","parent_id":"a"}""", sub.toString())
        assertTrue("an id the server accepts", Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(top))
    }

    @Test fun `an empty title or an unknown parent adds nothing`() = runBlocking {
        val rig = offline()
        assertNull(rig.repo.addTask("   "))
        assertNull(rig.repo.addTask("Kid", parentId = "nope"))
        assertEquals(0, rig.state().waiting)
    }

    // ---------- ticking ----------

    @Test fun `ticking a plain task takes its open subtasks along, undo brings exactly those back`() = runBlocking {
        val earlier = "2029-12-31T10:00:00.000Z"
        val rig = offline(
            task("a"), task("k1", "parent_id" to str("a")),
            task("k2", "parent_id" to str("a"), "done" to bool(true), "done_at" to str(earlier)),
        )
        rig.repo.setDone("a")
        val at = IsoTime.format(rig.now)
        assertEquals(emptyList<Task>(), rig.open())
        assertEquals(listOf(at, at, earlier), listOf("a", "k1", "k2").map { rig.repo.task(it)!!.json.text("done_at") })
        rig.repo.setDone("a") // already done: nothing
        rig.repo.undoDone("a")
        assertEquals(listOf("a", "k1"), rig.titles())
        assertTrue(rig.repo.task("k2")!!.done)
        assertEquals(listOf("""{"done":true}""", """{"done":false}"""), rig.bodies().map { it.toString() })
    }

    /** Mirrors store.test.ts 'afvinken van een herhalende taak schuift lokaal door en zet occurrence en een actie-id in de outbox'. */
    @Test fun `ticking a repeating task moves it on and puts occurrence and an action id in the outbox`() = runBlocking {
        val rig = offline(repeating())
        rig.repo.setDone("r")
        val t = rig.open().single()
        assertFalse(t.done)
        assertEquals("2030-01-14T09:00:00.000Z", t.repeat!!.at)
        assertEquals(Instant.parse("2030-01-14T09:00:00Z"), t.remindAt)
        val body = rig.bodies().single()
        assertEquals(true, body.flag("done"))
        assertEquals("2030-01-07T09:00:00.000Z", body.text("occurrence"))
        assertEquals(uuid(1), body.text("action"))
        assertEquals("the moment of the tick goes along", IsoTime.format(rig.now), body.text("at"))
    }

    /** Mirrors store.test.ts 'nogmaals tikken binnen het venster zet de oude stand terug' and store-volgorde.test.ts 'ongedaan maken noemt de afvinkactie, niet een lokaal voorspelde datum'. */
    @Test fun `undo puts the old state back and names the tick, not a date`() = runBlocking {
        val rig = offline(repeating())
        rig.repo.setDone("r")
        rig.now += 3_000
        rig.repo.undoDone("r")
        val t = rig.open().single()
        assertEquals("2030-01-07T09:00:00.000Z", t.repeat!!.at)
        assertEquals(Instant.parse("2030-01-07T09:00:00Z"), t.remindAt)
        assertEquals("""{"done":false,"undo":"${uuid(1)}"}""", rig.bodies().last().toString())
    }

    /** Mirrors store.test.ts 'twee keer doorschuiven en dan ongedaan maken zet de laatste stap terug, met het actie-id van die stap in de outbox'. */
    @Test fun `two ticks and one undo turn back the last step, with the action id of that step`() = runBlocking {
        val rig = offline(repeating())
        rig.repo.setDone("r")
        rig.repo.setDone("r")
        assertEquals("2030-01-21T09:00:00.000Z", rig.open().single().repeat!!.at)
        rig.repo.undoDone("r")
        assertEquals("2030-01-14T09:00:00.000Z", rig.open().single().repeat!!.at)
        val bodies = rig.bodies()
        assertEquals("2030-01-14T09:00:00.000Z", bodies[1].text("occurrence"))
        assertEquals(bodies[1].text("action"), bodies[2].text("undo"))
        assertFalse(bodies[0].text("action") == bodies[1].text("action"))
    }

    /** Mirrors store.test.ts 'een subtaak van een herhalende taak stuurt de keer van de parent mee, ook bij ongedaan maken'. */
    @Test fun `Complete and In 1 hour for a time that has passed do nothing, also on a subtask`() = runBlocking {
        val rig = offline(repeating(), task("k", "parent_id" to str("r"), "position" to num(2)), task("plain", "position" to num(3)))
        val first = "2030-01-07T09:00:00.000Z"
        assertTrue("written differently is the same time", rig.repo.setDone("r", "2030-01-07T09:00:00Z"))
        val now = rig.repo.task("r")!!
        assertFalse(rig.repo.setDone("r", first))
        assertFalse("the parent moved on", rig.repo.setDone("k", first))
        rig.repo.snooze("r", 60, first)
        assertEquals(now.raw, rig.repo.task("r")!!.raw)
        assertFalse(rig.repo.task("k")!!.done)
        rig.repo.snooze("r", 60, now.repeat!!.at)
        assertEquals(IsoTime.format(rig.now + 3_600_000L), rig.repo.task("r")!!.json.text("remind_at"))
        assertTrue("a task that does not repeat has no times to miss", rig.repo.setDone("plain", first))
    }

    @Test fun `a subtask of a repeating task sends the parent's occurrence, also on undo`() = runBlocking {
        val rig = offline(repeating(), task("k", "parent_id" to str("r")))
        rig.repo.setDone("k")
        rig.repo.undoDone("k")
        assertEquals(
            listOf("""{"done":true,"occurrence":"2030-01-07T09:00:00.000Z"}""", """{"done":false,"occurrence":"2030-01-07T09:00:00.000Z"}"""),
            rig.bodies().map { it.toString() },
        )
        assertFalse(rig.repo.task("k")!!.done)
    }

    /** Without the repeat rules on the phone (until `:logic` has them): the right change is sent, the server moves the task on. */
    @Test fun `without a repeat engine a repeating task shows done until the server answers`() = runBlocking {
        val rig = offline(repeating(), repeat = false)
        rig.repo.setDone("r")
        assertTrue(rig.repo.task("r")!!.done)
        assertEquals("2030-01-07T09:00:00.000Z", rig.bodies().single().text("occurrence"))
        rig.repo.undoDone("r")
        assertFalse(rig.repo.task("r")!!.done)
        assertEquals(uuid(1), rig.bodies().last().text("undo"))

        // The server's answer (it did move the task on) wins once it is there.
        rig.server.put(task("r", "remind_at" to str("2030-01-14T09:00:00.000Z"), "repeat" to buildJsonObject {
            put("rule", "FREQ=WEEKLY")
            put("start", "2030-01-07T09:00:00.000Z")
            put("at", "2030-01-14T09:00:00.000Z")
        }))
        rig.server.offline = false
        rig.server.intercept = { r -> if (r.method == "PATCH") json(rig.server.tasks.getValue("r").toString()) else null }
        rig.repo.refresh()
        assertEquals("2030-01-14T09:00:00.000Z", rig.open().single().repeat!!.at)
    }

    /** Mirrors store.test.ts 'toggleDone op andermans taak op naam doet niets'. */
    @Test fun `a task on someone else's name is not ticked`() = runBlocking {
        val other = buildJsonObject {
            put("id", "u2")
            put("name", "Alex")
        }
        val mine = buildJsonObject {
            put("id", "u1")
            put("name", "Sam")
        }
        val rig = offline(task("theirs", "claimed_by" to other), task("kid", "parent_id" to str("theirs")), task("mine", "claimed_by" to mine))
        rig.repo.setDone("theirs")
        rig.repo.setDone("kid")
        rig.repo.setDone("mine")
        assertEquals(listOf("kid", "theirs"), rig.titles())
        assertEquals(1, rig.state().waiting)
    }

    // A login taken over from the current app can be a key without a user id (from before accounts): the first sync
    // learns whose it is, and from then on "on my name" is known.
    @Test fun `a stored key without a user id learns it from the server`() = runBlocking {
        val mine = buildJsonObject {
            put("id", "u1")
            put("name", "Sam")
        }
        val rig = Rig(account = Rig.ACCOUNT.copy(userId = ""))
        rig.server.put(task("mine", "claimed_by" to mine))
        rig.repo.load()
        assertEquals(AccountState.LoggedIn("https://tick.test", ""), rig.repo.account.value)
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertEquals(AccountState.LoggedIn("https://tick.test", "u1"), rig.repo.account.value)
        assertEquals("u1", rig.accounts.load()!!.userId)
        rig.repo.setDone("mine")
        assertEquals(emptyList<String>(), rig.titles())
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertEquals("the database is still this account's: nothing was emptied", listOf("mine"), rig.done().map { it.id })
    }

    // ---------- editing ----------

    @Test fun `editing shows at once and keeps what the server sent that the app does not know`() = runBlocking {
        val rig = offline(task("a", "attachments" to num(2), "share" to buildJsonObject { put("role", "owner") }, "location_notified" to bool(true)))
        rig.repo.editTask("a") {
            put("title", "Call Sam")
            put("pinned", true)
            put("remind_at", "2030-03-01T07:30:00.000Z")
            put("location", JsonNull)
        }
        val t = rig.open().single()
        assertEquals("Call Sam", t.title)
        assertTrue(t.pinned)
        assertEquals(Instant.parse("2030-03-01T07:30:00Z"), t.remindAt)
        assertFalse("a new place setting starts unannounced", t.locationNotified)
        assertEquals("2", t.json["attachments"].toString())
        assertEquals("owner", t.json.child("share")!!.text("role"))
        assertEquals(OpType.UPDATE, rig.store.read { it.ops() }.single().type)
        rig.repo.editTask("a", buildJsonObject { })
        rig.repo.editTask("unknown") { put("title", "x") }
        assertEquals(1, rig.state().waiting)
    }

    /** Mirrors `applyLocal` in store.js ("if ('list' in fields) … x.list = fields.list"): moving a task takes its open subtasks along. */
    @Test fun `moving a task to another list takes its open subtasks along`() = runBlocking {
        val rig = offline(task("a"), task("k", "parent_id" to str("a")))
        rig.repo.editTask("a") { put("list", "Home") }
        assertEquals(listOf("Home", "Home"), rig.open().map { it.list })
        assertEquals(listOf(TaskList("Inbox", open = 0), TaskList("Home", open = 2)), rig.repo.lists.first())
    }

    // ---------- lists and settings ----------

    /** Mirrors `mergeLists` in public/lists.js: Inbox first, then by name; counted on the phone's tasks. */
    @Test fun `lists - Inbox first, then by name, with the phone's own count of open tasks`() {
        val server = listOf(
            TaskList("werk", id = "L2", open = 99, raw = "{\"name\":\"werk\"}"),
            TaskList("Inbox", id = "L1"),
            TaskList("Empty", id = "L3"),
        )
        val open = listOf(task("a", "list" to str("werk")), task("b", "list" to str("Boodschappen")), task("c", "list" to str("werk"))).map { it.asTask() }
        val done = listOf(task("d", "list" to str("Archive"), "done" to bool(true)).asTask())
        val lists = TickRepository.mergeLists(server, open, done)
        assertEquals(listOf("Inbox", "Archive", "Boodschappen", "Empty", "werk"), lists.map { it.name })
        assertEquals(listOf(0, 0, 1, 0, 2), lists.map { it.open })
        assertEquals(listOf("L1", null, null, "L3", "L2"), lists.map { it.id })
    }

    @Test fun `server config - test features and every yes-no by its JSON name`() {
        assertEquals(ServerConfig.NONE, TickRepository.serverConfig(null, null))
        assertEquals(ServerConfig.NONE, TickRepository.serverConfig("not json", null))
        val config = TickRepository.serverConfig(
            """{"vapidPublicKey":"k","testFeatures":["condall","voicetasks"],"voiceTasks":true,"aiManager":false,"later":{"x":1}}""",
            """{"timeZone":"Europe/Amsterdam","calendarFeeds":true,"voiceTasks":false,"maxUploadMb":10,"testFeatures":["old"]}""",
        )
        assertEquals(setOf("condall", "voicetasks"), config.testFeatures)
        assertEquals(mapOf("voiceTasks" to true, "aiManager" to false, "calendarFeeds" to true), config.flags)
    }
    @Test fun `the name of who is logged in comes with the server's settings`() = runBlocking {
        val rig = Rig()
        rig.repo.load()
        assertNull(rig.repo.userName.first())
        rig.repo.refresh()
        assertEquals("Sam", rig.repo.userName.first())
        assertNull(TickRepository.userName("""{"userName":"  "}"""))
        assertNull(TickRepository.userName("not json"))
    }
}
