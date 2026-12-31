package nl.detussenpartij.tick.core.takeover

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.PrefsAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.notify.PrefsReminderLedger
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.core.store.room.RoomStore
import nl.detussenpartij.tick.core.store.room.TickDatabase
import nl.detussenpartij.tick.core.sync.LogicRepeatEngine
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.uuid
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * Taking over what the app before this one kept (docs/switch-over.md). The stored texts are in the form that app writes
 * them: `Outbox.op`, `TickBody` and `Prefs.setTap` in android/app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TakeOverTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val prefs: SharedPreferences get() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)
    private val sam = Rig.ACCOUNT
    private val now = Instant.parse("2030-01-07T09:00:00Z").toEpochMilli()
    private val synced = now - 10 * 60_000
    private val open = ArrayList<RoomStore>()
    private var arms = 0
    private val hook: (Context) -> Unit = { arms++ }

    init {
        SyncHooks.takenOver += hook
    }

    @After fun close() {
        SyncHooks.takenOver -= hook
        open.forEach { it.close() }
    }

    // ---------- what the old app writes ----------

    private fun put(vararg values: Pair<String, Any>) = prefs.edit().apply {
        for ((k, v) in values) if (v is Long) putLong(k, v) else putString(k, v as String)
    }.commit()

    private fun quoted(o: Any) = org.json.JSONObject.quote(o.toString())

    private fun op(kind: String, id: String, body: String, at: Long, title: String = "", task: JsonObject? = null, more: String = "") =
        """{"k":"$kind:$id:$at:$at","op":"$kind","id":"$id","body":${quoted(body)},"at":$at,"q":$at,"title":"$title","tries":0,"next":0${task?.let { ",\"task\":$it" }.orEmpty()}$more}"""

    private fun done(id: String, at: Long, occurrence: String? = null, more: String = "") =
        op("done", id, """{${occurrence?.let { "\"occurrence\":\"$it\"," }.orEmpty()}"at":"${Instant.ofEpochMilli(at)}","action":"android-$at"}""", at, more = more)

    private fun reopen(id: String, ticked: Long, at: Long) = op("reopen", id, """{"undo":"android-$ticked","at":"${Instant.ofEpochMilli(at)}"}""", at)

    private fun create(id: String, title: String, at: Long, more: String = "") =
        op("create", id, """{"id":"$id","title":"$title","list":"Home"$more}""", at, title, task(id, "title" to str(title), "list" to str("Home")))

    private val a = uuid(1)
    private val b = uuid(2)
    private val c = uuid(3)
    private val fresh = uuid(9)

    private fun home() = listOf(task(a, "title" to str("Bread")), task(b, "title" to str("Milk")), task(c, "title" to str("Bins")))

    private fun old(tasks: List<JsonObject> = home(), outbox: List<String> = emptyList()) =
        put("cache" to JsonArray(tasks).toString(), "outbox" to outbox.joinToString(",", "[", "]"), "lastSync" to synced)

    // ---------- the app starts ----------

    private fun start(name: String = "tick.db", account: Account? = sam, at: Long = now): Pair<RoomStore, TakeOver> {
        val takeOver = TakeOver(app, { account }) { at }
        val store = RoomStore { TickDatabase.open(app, name).also { db -> takeOver.into(RoomStore { db }) } }
        open += store
        return store to takeOver
    }

    private fun <T> RoomStore.see(block: (StoreTx) -> T): T = runBlocking { read(block) }

    /** A write, off the main thread as Room wants it. */
    private fun RoomStore.work(block: (StoreTx) -> Unit) = runBlocking(kotlinx.coroutines.Dispatchers.IO) { now(block) }
    private fun RoomStore.titles() = see { tx -> tx.allTasks().filter { !it.done && !it.deleted }.map { it.title }.sorted() }

    @Test fun `the tasks are there at once, with whose they are and when they were fetched`() {
        old()
        val (store, takeOver) = start()
        assertEquals(listOf("Bins", "Bread", "Milk"), store.titles())
        assertTrue(takeOver.settled)
        assertEquals("https://tick.test|u1", store.see { it.meta(Meta.OWNER) })
        assertEquals(synced.toString(), store.see { it.meta(Meta.LAST_SYNC) })
        assertEquals("this app reminds from now on", now.toString(), store.see { it.meta(Meta.FIRST_SYNC) })
        assertEquals("no tips for a beginner", "known", store.see { it.meta(Meta.FIRST_USE) })
        assertEquals(1, arms)
    }

    @Test fun `what waited goes to the server in its order, with its own ids and times, and a repeat changes nothing`() {
        val tick = now - 60_000
        old(outbox = listOf(done(a, tick), create(fresh, "Cheese", tick + 1000), done(b, tick + 2000), reopen(b, tick + 2000, tick + 4000), done(fresh, tick + 5000)))
        val (store, _) = start()
        assertEquals("shown as they will be", listOf("Bins", "Milk"), store.titles())
        val ops = store.see { it.ops() }
        assertEquals(listOf(OpType.UPDATE to a, OpType.CREATE to fresh, OpType.UPDATE to b, OpType.UPDATE to b, OpType.UPDATE to fresh), ops.map { it.type to it.taskId })
        assertEquals(listOf(tick, tick + 1000, tick + 2000, tick + 4000, tick + 5000), ops.map { it.at })

        val rig = Rig(wrap = { store }).also { it.now = now }
        home().forEach { rig.server.put(it) }
        // The old app got as far as sending the new task and the first tick, and was replaced before it heard so.
        rig.server.tasks[fresh] = task(fresh, "title" to str("Cheese"), "list" to str("Home"))
        assertEquals(SyncResult.Ok, runBlocking { rig.engine.sync() })
        val sent = rig.transport.requests.filter { it.method != "GET" }
        assertEquals(listOf("PATCH /api/tasks/$a", "POST /api/tasks", "PATCH /api/tasks/$b", "PATCH /api/tasks/$b", "PATCH /api/tasks/$fresh"), sent.map { it.line() })
        assertEquals("the number by which the server knows a tick again", "android-$tick", sent[0].json().text("action"))
        assertEquals(Instant.ofEpochMilli(tick).toString(), sent[0].json().text("at"))
        assertEquals(true, sent[0].json().flag("done"))
        assertEquals(fresh, sent[1].json().text("id"))
        assertEquals("android-${tick + 2000}", sent[3].json().text("undo"))
        assertEquals(false, sent[3].json().flag("done"))
        assertEquals(4, rig.server.tasks.size)
        assertEquals(emptyList<OutboxOp>(), store.see { it.ops() })
        assertEquals(listOf("Bins", "Milk"), store.titles())
    }

    @Test fun `a tick of a repeating task moves it on, once, and Undo still turns it back`() {
        val time = "2030-01-07T08:00:00.000Z"
        val bins = task(c, "title" to str("Bins"), "remind_at" to str(time), "notified" to bool(true),
            "repeat" to JsonObject(mapOf("rule" to str("FREQ=DAILY"), "start" to str(time), "at" to str(time))))
        old(listOf(bins), listOf(done(c, now - 5_000, occurrence = time)))
        val (store, _) = start()
        val moved = store.see { it.task(c) }!!
        assertEquals("2030-01-08T08:00:00.000Z", moved.repeat?.at)
        val rig = Rig(wrap = { store }, repeat = LogicRepeatEngine).also { it.now = now; it.server.put(bins); it.server.repeat = LogicRepeatEngine }
        assertEquals(SyncResult.Ok, runBlocking { rig.engine.sync() })
        assertEquals("2030-01-08T08:00:00.000Z", store.see { it.task(c) }!!.repeat?.at)
    }

    @Test fun `ticked in the widget and sent, but not fetched since, is not open again`() {
        old()
        put("pending" to """{"$a":${now - 30_000},"gone":5,"$b":"x"}""")
        val (store, _) = start()
        assertEquals(listOf("Bins", "Milk"), store.titles())
        assertEquals("nothing to send for it", 0, store.see { it.ops() }.size)
    }

    @Test fun `only once, also over many starts`() {
        old(outbox = listOf(done(a, now - 5_000)))
        start().first.titles()
        val (store, takeOver) = start()
        assertEquals(1, store.see { it.ops() }.size)
        assertNull("nothing to do any more", takeOver.tookMs)
        assertEquals(1, arms)
    }

    @Test fun `a login without a user id learns it at the first sync, and that is no reason to take over again`() {
        val nameless = sam.copy(userId = "")
        old(outbox = listOf(done(a, now - 5_000)))
        val (store, _) = start(account = nameless)
        val rig = Rig(account = nameless, wrap = { store }).also { it.now = now; home().forEach { t -> it.server.put(t) } }
        assertEquals(SyncResult.Ok, runBlocking { rig.engine.sync() })
        assertEquals("u1", rig.accounts.load()?.userId)
        // Opened again elsewhere: a tick that is sent once more would be a fault somebody sees.
        rig.server.tasks[a] = task(a, "title" to str("Bread"))
        rig.now += 60_000
        assertEquals(SyncResult.Ok, runBlocking { rig.engine.sync() })
        val (again, over) = start()
        assertNull(over.tookMs)
        assertEquals(0, again.see { it.ops() }.size)
        assertEquals(listOf("Bins", "Bread", "Milk"), again.titles())
        assertEquals("https://tick.test|u1", again.see { it.meta(Meta.OWNER) })
    }

    @Test fun `ended right after the database was filled, the next start only does the rest`() {
        old(outbox = listOf(done(a, now - 5_000)))
        val (first, _) = start()
        first.titles()
        // As if the process was ended before the mark reached the preferences.
        prefs.edit().remove("nextLeft").remove("nextSince").commit()
        val (store, _) = start()
        assertEquals(1, store.see { it.ops() }.size)
        assertEquals("what features do may come twice", 2, arms)
        assertTrue(prefs.contains("nextLeft"))
    }

    @Test fun `ended while the database was being filled, nothing of it is there and the next start does it all`() {
        old(outbox = listOf(done(a, now - 5_000)))
        val db = TickDatabase.open(app, "half.db")
        val half = RoomStore { db }
        try {
            half.work { tx ->
                tx.putTask(task(a).asTask())
                error("the phone went off")
            }
        } catch (_: IllegalStateException) {
        }
        half.close()
        val (store, _) = start("half.db")
        assertEquals(listOf("Bins", "Milk"), store.titles())
        assertEquals(1, store.see { it.ops() }.size)
    }

    @Test fun `the old data is only read`() {
        old(outbox = listOf(done(a, now - 5_000)))
        put("pending" to """{"$a":${now - 5_000}}""", "widget_7_view" to "Home", "quickDraft" to """{"title":"Tea"}""")
        val before = prefs.all.toMap()
        start().first.titles()
        assertEquals(before, prefs.all - setOf("nextLeft", "nextSince", "nextBrowser", "nextLogin"))
    }

    @Test fun `broken and half-written data is left out by itself`() {
        val good = done(b, now - 5_000)
        put(
            "cache" to """[${task(a, "title" to str("Bread"))},null,7,{"title":"no id"},{"id":""},${task(b)},{"id":"$c","title":"Bins","repeat":"x","location":[],"position":"y"}]""",
            "outbox" to """[null,{},{"op":"done"},{"op":"fly","id":"$a"},{"op":"create","id":"$fresh","body":"{half"},{"op":"reopen","id":"$c","body":"","at":"soon"},{"k":1,"op":"done","id":"$a","body":"{\"at\":"},$good]""",
            "lastSync" to synced,
        )
        val (store, takeOver) = start()
        assertEquals("what can be read is there", listOf("Bins"), store.titles())
        assertTrue(takeOver.settled)
        val ops = store.see { it.ops() }
        assertEquals(listOf(c, a, b), ops.map { it.taskId })
        assertEquals("a tick with a broken body is still a tick", """{"done":true,"at":"2030-01-07T09:00:00.000Z","action":"android-$now"}""", ops[1].body)
        for (text in listOf("", "[", "{}", "null", "[[[")) {
            prefs.edit().clear().commit()
            put("cache" to text, "outbox" to text)
            val (empty, over) = start("broken-${text.hashCode()}.db")
            assertEquals(emptyList<String>(), empty.titles())
            assertTrue(over.settled)
        }
        prefs.edit().clear().putLong("cache", 5).putBoolean("outbox", true).commit()
        assertEquals("another kind of value", emptyList<String>(), start("kind.db").first.titles())
    }

    @Test fun `a phone that was not linked, and one that never had the old app, start as new`() {
        start("new.db", account = null).first.let { assertEquals(emptyList<String>(), it.titles()); assertNull(it.see { tx -> tx.meta(Meta.LAST_SYNC) }) }
        assertFalse(prefs.contains("nextLeft"))
        prefs.edit().clear().commit()
        old()
        val (store, _) = start("out.db", account = null)
        assertEquals("logged out: nobody's tasks are shown", emptyList<String>(), store.titles())
        assertEquals("a login that is still to come does what features need", 0, arms)
        prefs.edit().clear().commit()
        start("bare.db").first.titles()
        assertEquals("linked, but it never fetched anything", 1, arms)
        assertTrue(prefs.contains("nextSince"))
    }

    @Test fun `without a refresh since the login there is no time and no list to believe`() {
        put("outbox" to "[${create(fresh, "Cheese", now)}]")
        val (store, _) = start()
        assertEquals(listOf("Cheese"), store.titles())
        assertNull(store.see { it.meta(Meta.LAST_SYNC) })
    }

    @Test fun `a reminder of before the update does not ring again, one after it does`() {
        fun at(ms: Long) = str(IsoTime.format(ms))
        old(listOf(task(a, "remind_at" to at(now - 60_000)), task(b, "remind_at" to at(now - 3 * 86_400_000L)), task(c, "remind_at" to at(now + 60_000))))
        start().first.titles()
        assertEquals(setOf("$a|${now - 60_000}", "$b|${now - 3 * 86_400_000L}"), PrefsReminderLedger(app).all().keys)
        assertEquals(now, prefs.getLong("nextSince", 0))
    }

    @Test fun `the old jobs and the old channel go, others stay`() {
        old()
        val jobs = app.getSystemService(JobScheduler::class.java)
        for (id in listOf(1, 2, 3, 4, 5, 6, 7, 101)) jobs.schedule(JobInfo.Builder(id, ComponentName(app, "nl.detussenpartij.tick.SyncJob")).setMinimumLatency(60_000).build())
        val nm = app.getSystemService(NotificationManager::class.java)
        for (id in listOf("nietopgeslagen", "locatie", "updates")) nm.createNotificationChannel(NotificationChannel(id, id, NotificationManager.IMPORTANCE_LOW))
        start().first.titles()
        assertEquals(listOf(101), jobs.allPendingJobs.map { it.id })
        assertEquals(setOf("locatie", "updates"), nm.notificationChannels.map { it.id }.toSet())
    }

    // ---------- the way back ----------

    private fun back(store: RoomStore, takeOver: TakeOver, account: Account = sam) = WayBack(app, store, nl.detussenpartij.tick.core.account.Sessions(nl.detussenpartij.tick.core.account.MemoryAccountStore(account))) { takeOver.settled }

    @Test fun `the old app finds the changes it can send, and the list of now`() {
        old()
        val (store, takeOver) = start()
        store.work { tx ->
            tx.addOp(OutboxOp(type = OpType.UPDATE, taskId = a, at = now, title = "Bread", body = """{"done":true,"at":"x","action":"android-5"}"""))
            tx.addOp(OutboxOp(type = OpType.CREATE, taskId = fresh, at = now, title = "Tea", body = """{"id":"$fresh","title":"Tea"}""", task = task(fresh).toString()))
            tx.addOp(OutboxOp(type = OpType.UPDATE, taskId = b, at = now, body = """{"title":"Oat milk"}"""))
            tx.addOp(OutboxOp(type = OpType.DELETE, taskId = b, at = now))
            tx.addOp(OutboxOp(type = OpType.UPDATE, taskId = c, at = now, title = "Bins", body = """{"done":true}"""))
            tx.removeTask(b)
        }
        runBlocking { back(store, takeOver).leave(list = false) }
        val left = OldApp.objects(prefs.getString("outbox", null))
        assertEquals(listOf("done" to a, "create" to fresh, "done" to c), left.map { it.text("op") to it.text("id") })
        assertEquals("""{"at":"x","action":"android-5"}""", left[0].text("body"))
        assertEquals("a plain tick has its moment in the change itself", """{"at":"${nl.detussenpartij.tick.core.model.IsoTime.format(now)}"}""", left[2].text("body"))
        assertEquals(listOf("Bread", "Bins").sorted(), OldApp.tasks(prefs.getString("cache", null)).map { it.title }.sorted())
        val (again, over) = start()
        assertEquals("this app's own copy is no reason to take over", 5, again.see { it.ops() }.size)
        assertNull(over.tookMs)
    }

    @Test fun `after a return the changes the old app sent are gone, its new ones come, and the others are still there`() {
        old()
        val (store, takeOver) = start()
        store.work { tx ->
            tx.addOp(OutboxOp(type = OpType.UPDATE, taskId = a, at = now, body = """{"done":true,"action":"android-5"}"""))
            tx.addOp(OutboxOp(type = OpType.CREATE, taskId = fresh, at = now, body = """{"id":"$fresh","title":"Tea"}""", task = task(fresh, "title" to str("Tea")).toString()))
            tx.addOp(OutboxOp(type = OpType.UPDATE, taskId = fresh, at = now, body = """{"title":"Green tea"}"""))
        }
        runBlocking { back(store, takeOver).leave(list = false) }
        // The old app sent the tick, not yet the new task, refreshed, and had a tick of its own.
        val kept = OldApp.objects(prefs.getString("outbox", null))[1]
        put("outbox" to "[$kept,${done(b, now + 60_000)}]", "cache" to JsonArray(home().drop(1) + task(fresh, "title" to str("Tea"))).toString(), "lastSync" to now + 30_000)
        val (again, _) = start(at = now + 120_000)
        assertEquals(listOf(fresh, fresh, b), again.see { it.ops() }.map { it.taskId })
        assertEquals("in the order in which they belong", listOf(OpType.CREATE, OpType.UPDATE, OpType.UPDATE), again.see { it.ops() }.map { it.type })
        assertEquals(listOf("Bins", "Green tea"), again.titles())
    }

    @Test fun `somebody else logged in with the old app meanwhile finds nothing of the one before`() {
        old(outbox = listOf(done(a, now - 5_000)))
        start().first.titles()
        val alex = Account("https://tick.test", "tick_alex", "u2")
        put("outbox" to "[]", "cache" to "[${task(uuid(50), "title" to str("Of Alex"))}]", "lastSync" to now + 1)
        val (store, _) = start(account = alex)
        assertEquals(listOf("Of Alex"), store.titles())
        assertEquals(0, store.see { it.ops() }.size)
        assertEquals("https://tick.test|u2", store.see { it.meta(Meta.OWNER) })
    }

    @Test fun `nothing is written over the old data when the takeover did not work`() {
        old()
        val (store, _) = start()
        store.titles()
        val before = prefs.getString("cache", null)
        store.work { tx -> tx.removeTask(a) }
        val failed = TakeOver(app, { error("no disk") })
        runBlocking(kotlinx.coroutines.Dispatchers.IO) { failed.into(store) }
        assertFalse(failed.settled)
        runBlocking { back(store, failed).leave(list = true) }
        assertEquals(before, prefs.getString("cache", null))
    }

    // ---------- whose the browser's notifications are ----------

    private val accounts get() = PrefsAccountStore(app)
    private val whose get() = accounts.browserOwner()

    @Test fun `the browser's notifications are of the account that was taken over, until its login ends`() {
        accounts.save(sam)
        old()
        start().first.titles()
        assertEquals("https://tick.test|u1", whose)
        // An end that did not get further than this, and a start after it.
        Sessions(accounts).end(mayReturn = false)
        assertNull(whose)
        start().first.titles()
        assertNull("the next start does not bring it back", whose)
    }

    @Test fun `linked in the old app but never fetched - of that account too, and nobody's without a login`() {
        start("bare.db").first.titles()
        assertEquals("https://tick.test|u1", whose)
        prefs.edit().clear().commit()
        old()
        start("out.db", account = null).first.titles()
        assertNull(whose)
    }

    @Test fun `a login made in this app never gets the browser's notifications`() {
        start("new.db", account = null).first.titles()
        Sessions(accounts).begin(sam)
        start("new.db").first.titles()
        assertNull(whose)
    }

    @Test fun `after a return to the old app they are of who is logged in there, also when nothing else changed`() {
        old()
        val (store, takeOver) = start()
        store.titles()
        store.work { tx -> tx.removeTask(a) }
        runBlocking { back(store, takeOver).leave(list = true) }
        accounts.save(sam)
        val sessions = Sessions(accounts)
        sessions.end(mayReturn = false)
        sessions.begin(sam)
        start().first.titles()
        assertNull("only this app ran in between", whose)
        // The old app came back, fetched, and had nothing waiting: the queue is as this app left it.
        put("lastSync" to now + 60_000)
        start(at = now + 120_000).first.titles()
        assertEquals("https://tick.test|u1", whose)
    }

    // ---------- the question to log in once more ----------

    private fun asks(account: Account) = LoginOnce.due(app, account)

    /** Another run of the app before this one: it fetched, with the login [account] has. */
    private fun oldRan(account: Account, minutes: Long): Account {
        put("lastSync" to now + minutes * 60_000)
        start(account = account, at = now + (minutes + 1) * 60_000).first.titles()
        return account
    }

    @Test fun `a login that was taken over is asked to log in once more, until Later or another key`() {
        old()
        start().first.titles()
        assertTrue(asks(sam))
        start().first.titles()
        assertTrue("at every start", asks(sam))
        assertFalse("the key of this app", asks(sam.copy(token = "tick_own", kind = Account.KIND_APP)))
        assertFalse("a key that was pasted here", asks(sam.copy(token = "tick_pasted")))
        LoginOnce.later(app, sam)
        assertFalse(asks(sam))
        start().first.titles()
        assertFalse("for good", asks(sam))
        assertFalse("the key itself is not kept a second time", prefs.getString(LoginOnce.KEY, "")!!.contains(sam.token))
    }

    @Test fun `after a return it asks again only when the key is an old one again`() {
        old()
        start().first.titles()
        LoginOnce.later(app, sam)
        assertFalse("the same old key", asks(oldRan(sam, 5)))
        assertFalse("the key this app got", asks(oldRan(sam.copy(token = "tick_own", kind = Account.KIND_APP), 10)))
        assertTrue("logged in again in the old app", asks(oldRan(sam.copy(token = "tick_old2"), 15)))
        // The old app sent something, so its queue is another one.
        LoginOnce.later(app, sam.copy(token = "tick_old2"))
        put("outbox" to "[${done(b, now)}]")
        assertFalse(asks(oldRan(sam.copy(token = "tick_old2"), 20)))
    }

    @Test fun `somebody new is not asked, somebody who was never fetched for is`() {
        start("new.db", account = null).first.titles()
        start("new.db").first.titles()
        assertFalse("logged in here", asks(sam))
        prefs.edit().clear().commit()
        start("bare.db").first.titles()
        assertTrue("linked in the old app", asks(sam))
    }

    @Test fun `taken over by a version that did not write it down - asked all the same, but not after a login here`() {
        old()
        start().first.titles()
        prefs.edit().remove(LoginOnce.KEY).commit()
        start(account = sam.copy(kind = Account.KIND_APP)).first.titles()
        assertFalse(prefs.contains(LoginOnce.KEY))
        start().first.titles()
        assertTrue(asks(sam))
        prefs.edit().remove(LoginOnce.KEY).remove("nextBrowser").commit()
        start().first.titles()
        assertFalse("that login is over", asks(sam))
    }

    @Test fun `somebody else after a return is asked for their own key`() {
        old()
        start().first.titles()
        LoginOnce.later(app, sam)
        put("outbox" to "[]", "cache" to "[${task(uuid(50), "title" to str("Of Alex"))}]", "lastSync" to now + 1)
        startCleaning(alex).titles()
        assertTrue(asks(alex))
        assertFalse(asks(sam))
    }

    // ---------- somebody else after a return ----------

    private val alex = Account("https://tick.test", "tick_alex", "u2")
    private val cleaned = ArrayList<String>()

    /** As [start], and what is cleaned up outside the database is written down; [then] is done in it. */
    private fun startCleaning(account: Account?, then: () -> Unit = {}): RoomStore {
        val takeOver = TakeOver(app, { account }, clean = { cleaned += "mayReturn ${it.mayReturn}, taken ${it.taken}, ${PrefsReminderLedger(app).all().size} shown"; then() }) { now + 60_000 }
        return RoomStore { TickDatabase.open(app).also { db -> takeOver.into(RoomStore { db }) } }.also { open += it }
    }

    @Test fun `somebody else after a return - what this app kept goes first, by the way every login ends, and again when the app was ended in between`() {
        old()
        start().first.titles()
        put("outbox" to "[${create(fresh, "Of Alex too", now)}]", "cache" to "[${task(uuid(50), "title" to str("Of Alex"), "remind_at" to str(IsoTime.format(now - 60_000)))}]", "lastSync" to now + 1, "keyKind" to "app")
        startCleaning(alex) { error("ended here") }.see { tx ->
            assertEquals("still whose it was: the next start does it again", "https://tick.test|u1", tx.meta(Meta.OWNER))
        }
        val store = startCleaning(alex)
        assertEquals(listOf("Of Alex", "Of Alex too"), store.titles())
        assertEquals("before anything of Alex is written down", List(2) { "mayReturn false, taken true, 0 shown" }, cleaned)
        assertEquals("what was due for Alex does not ring again", 1, PrefsReminderLedger(app).all().size)
        assertFalse(prefs.contains("keyKind"))
        assertEquals("https://tick.test|u2", whose)
        startCleaning(alex).titles()
        assertEquals("once", 2, cleaned.size)
    }

    @Test fun `the same person after a return keeps everything, also with a login that does not say whose it is`() {
        for (again in listOf(sam, sam.copy(token = "tick_new"), sam.copy(token = "tick_new", userId = ""))) {
            old()
            val name = "same-${again.hashCode()}.db"
            start(name).first.work { tx -> tx.addOp(OutboxOp(type = OpType.UPDATE, taskId = a, at = now, body = """{"title":"Rye bread"}""")) }
            put("cache" to JsonArray(home()).toString(), "outbox" to "[${done(b, now)}]", "lastSync" to now + 1)
            val takeOver = TakeOver(app, { again }, clean = { cleaned += "cleaned" }) { now + 60_000 }
            val store = RoomStore { TickDatabase.open(app, name).also { db -> takeOver.into(RoomStore { db }) } }.also { open += it }
            assertEquals(listOf("Bins", "Rye bread"), store.titles())
            assertEquals(2, store.see { it.ops() }.size)
            prefs.edit().clear().commit()
        }
        assertEquals(emptyList<String>(), cleaned)
    }

    @Test fun `logged out in the old app after a return - nothing is left to see, and only what was not sent waits for the same person`() {
        old()
        start().first.work { tx -> tx.addOp(OutboxOp(type = OpType.UPDATE, taskId = a, at = now, body = """{"title":"Rye bread"}""")) }
        // As the old app does it: `Prefs.setToken(c, "")` and `wipeAccountData`.
        put("cache" to "[]", "token" to "", "userId" to "")
        prefs.edit().remove("outbox").commit()
        val store = startCleaning(null)
        assertEquals(emptyList<String>(), store.see { tx -> tx.allTasks().map { it.title } })
        assertNull(store.see { it.meta(Meta.LAST_SYNC) })
        assertEquals("https://tick.test|u1", store.see { it.meta(Meta.OWNER) })
        assertEquals(1, store.see { it.ops() }.size)
        assertEquals(1, cleaned.size)
        assertTrue(cleaned.single(), cleaned.single().startsWith("mayReturn true, taken false"))
        assertNull(whose)
        startCleaning(null).titles()
        assertEquals("once", 1, cleaned.size)
    }

    @Test fun `a login that ended in this app is not taken for one the old app ended`() {
        old()
        start().first.titles()
        prefs.edit().remove("token").commit()
        startCleaning(null).titles()
        assertEquals(emptyList<String>(), cleaned)
    }
}
