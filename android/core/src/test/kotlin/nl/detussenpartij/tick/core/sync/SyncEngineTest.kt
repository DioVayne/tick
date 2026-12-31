package nl.detussenpartij.tick.core.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.testing.FakeTransport
import nl.detussenpartij.tick.core.testing.FlakyStore
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.uuid
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The sync engine and the outbox against a fake server. Each test names the test of the PWA's store it mirrors
 * (`test/store*.test.ts`), or the rule in `public/store.js` / `Outbox.java` when the PWA has no test of its own.
 */
class SyncEngineTest {
    private val rig = Rig()
    private val server get() = rig.server
    private val transport get() = rig.transport

    // ---------- a plain round ----------

    /** Rule (D1 cost): a sync that has nothing to send only reads. */
    @Test fun `a plain round reads and never writes to the server`() = runBlocking {
        server.put(task("a"), task("b"))
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertEquals(listOf("a", "b"), rig.titles().sorted())
        assertEquals(emptyList<String>(), transport.writes())
        assertEquals(
            setOf("GET /api/tasks", "GET /api/tasks?done=1&limit=100", "GET /api/lists", "GET /api/config", "GET /config.js", "GET /api/hello"),
            transport.lines().toSet(),
        )
        assertEquals(rig.now, rig.state().lastSync)
    }

    /** Rule: UI flows emit only when data really changed; a round that brings the same tasks writes nothing. */
    @Test fun `a round that brings nothing new writes no task`() = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        val before = rig.store.read { it.allTasks() }
        rig.now += 1
        val writes = rig.store.writes
        rig.engine.sync(Parts.TASKS)
        assertEquals(before, rig.store.read { it.allTasks() })
        // Only the moment of the last sync changed.
        assertEquals(writes + 1, rig.store.writes)
    }

    /** The periodic job: one request when nothing waits, once the phone has the server's settings. */
    @Test fun `the background round is one request`() = runBlocking {
        rig.engine.sync(Parts.ALL)
        transport.clear()
        rig.now += SyncEngine.CONFIG_EVERY_MS
        rig.engine.sync(Parts.TASKS)
        assertEquals(listOf("GET /api/tasks"), transport.lines())
    }

    /** After the switch-over nobody may open the app for days: what the server allows and its time zone must be known then too. */
    @Test fun `a background round fetches the settings the phone does not have yet, once`() = runBlocking {
        server.timeZone = "America/New_York"
        rig.engine.sync(Parts.TASKS)
        assertEquals(setOf("GET /api/tasks", "GET /api/config", "GET /config.js"), transport.lines().toSet())
        assertTrue(rig.repo.serverConfig.first().flag("calendarFeeds"))
        assertEquals("America/New_York", rig.engine.timeZone.id)
        transport.clear()
        rig.engine.sync(Parts.TASKS)
        assertEquals(listOf("GET /api/tasks"), transport.lines())
    }

    /** Only sending ([Parts.NONE]) and only the lists stay as light as they were. */
    @Test fun `a round without the tasks does not ask for missing settings`() = runBlocking {
        rig.engine.sync(Parts(lists = true))
        assertEquals(listOf("GET /api/lists"), transport.lines())
    }

    /** store.js loadOnce: the server's settings are not fetched again within the hour, unless the user asks. */
    @Test fun `the settings are fetched once an hour, or when the user refreshes`() = runBlocking {
        rig.engine.sync(Parts.ALL)
        transport.clear()
        rig.engine.sync(Parts.ALL)
        assertFalse(transport.lines().any { "config" in it })
        rig.now += SyncEngine.CONFIG_EVERY_MS
        rig.engine.sync(Parts.ALL)
        assertTrue("GET /api/config" in transport.lines() && "GET /config.js" in transport.lines())
        transport.clear()
        rig.repo.refresh()
        assertTrue("GET /config.js" in transport.lines())
    }

    @Test fun `the time zone and the feature switches come from the server and are kept`() = runBlocking {
        server.timeZone = "America/New_York"
        rig.repo.refresh()
        assertEquals("America/New_York", rig.repo.timeZone.first().id)
        assertEquals("America/New_York", rig.engine.timeZone.id)
        val config = rig.repo.serverConfig.first()
        assertTrue(config.testFeature("condall"))
        assertTrue(config.flag("voiceTasks"))
        assertFalse(config.flag("makeSmaller"))
        assertTrue("a yes/no from /config.js", config.flag("calendarFeeds"))
        // Stored: offline the next start still knows.
        assertEquals("America/New_York", rig.store.read { it.meta(Meta.ZONE) })
    }

    @Test fun `a zone the phone does not know leaves the phone's own zone`() = runBlocking {
        server.timeZone = "Mars/Olympus"
        rig.repo.refresh()
        assertEquals(ZoneId.systemDefault(), rig.repo.timeZone.first())
    }

    // ---------- the outbox ----------

    /** Mirrors store.js drainOutbox ("speelt de outbox op volgorde af"): changes made offline go out in the order made. */
    @Test fun `changes made offline are sent in the order they were made`() = runBlocking {
        server.put(task(uuid(90)))
        rig.repo.refresh()
        server.offline = true
        val a = rig.repo.addTask("First")!!
        rig.repo.editTask(uuid(90)) { put("title", str("Renamed")) }
        val b = rig.repo.addTask("Second")!!
        rig.repo.setDone(a)
        assertEquals(4, rig.state().waiting)
        assertTrue(rig.state().offline)
        // Shown at once, before the server knows.
        assertEquals(listOf("Second", "Renamed"), rig.titles())
        assertEquals(listOf("First"), rig.done().map { it.title })

        server.offline = false
        transport.clear()
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertEquals(
            listOf("POST /api/tasks", "PATCH /api/tasks/${uuid(90)}", "POST /api/tasks", "PATCH /api/tasks/$a"),
            transport.writes(),
        )
        assertEquals(0, rig.state().waiting)
        assertEquals("Renamed", server.title(uuid(90)))
        assertEquals(listOf("Second", "Renamed"), rig.titles().filter { it != "First" })
        assertNotNull(b)
    }

    /** Mirrors store-opzij.test.ts 'offline of een netwerkfout telt niet als poging'. */
    @Test fun `no connection keeps the change and counts nothing against it`() = runBlocking {
        server.offline = true
        rig.repo.addTask("Milk")
        repeat(3) { rig.repo.refresh() }
        val op = rig.store.read { it.ops() }.single()
        assertEquals(0, op.attempts)
        assertNull(op.firstFailAt)
        assertEquals(SyncResult.Offline, rig.repo.refresh())
        assertTrue(rig.state().offline)
        assertNull(rig.state().errorKey)

        server.offline = false
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertEquals(listOf("Milk"), server.tasks.values.map { it.text("title") })
        assertFalse(rig.state().offline)
    }

    /** For a status line that only mentions waiting changes after a moment (the widget). */
    @Test fun `the state says since when the oldest change waits`() = runBlocking {
        rig.repo.refresh()
        assertNull(rig.state().waitingSince)
        server.offline = true
        val first = rig.now
        rig.repo.addTask("First")
        rig.now += 20_000
        rig.repo.addTask("Second")
        assertEquals(2, rig.state().waiting)
        assertEquals(first, rig.state().waitingSince)

        server.offline = false
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertNull(rig.state().waitingSince)
    }

    /** Mirrors test/offline.test.ts 'is idempotent: hetzelfde id opnieuw geeft de bestaande taak'. */
    @Test fun `a new task whose answer was lost is sent again with the same id and exists once`() = runBlocking {
        server.intercept = { r ->
            if (r.method == "POST") {
                server.intercept = { null }
                server(r) // the server did create it …
                throw IOException("the answer never arrived") // … but the phone never heard
            } else null
        }
        val id = rig.repo.addTask("Once")!!
        assertEquals(1, rig.state().waiting)
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertEquals(listOf(id), server.tasks.keys.toList())
        assertEquals(2, transport.writes().size)
        assertEquals(listOf("Once"), rig.titles())
        assertEquals(0, rig.state().waiting)
    }

    /** Mirrors store-volgorde.test.ts 'een PATCH uit de outbox draagt x-tick-op met apparaat en volgnummer; aanmaken niet'. */
    @Test fun `a PATCH carries x-tick-op with device and number, a create does not`() = runBlocking {
        server.offline = true
        val id = rig.repo.addTask("Bread")!!
        rig.repo.editTask(id) { put("title", str("Brown bread")) }
        server.offline = false
        rig.repo.refresh()
        val post = transport.requests.first { it.method == "POST" }
        val patch = transport.requests.first { it.method == "PATCH" }
        assertNull(post.headers["x-tick-op"])
        val device = rig.store.read { it.meta(Meta.DEVICE) }!!
        assertEquals("$device:2", patch.headers["x-tick-op"])
        assertTrue("the server takes [A-Za-z0-9-]{8,64}", Regex("[A-Za-z0-9-]{8,64}").matches(device))
    }

    /** Mirrors store.test.ts 'een wijziging uit de outbox draagt at (gemaakt) en sent (verstuurd): de nieuwste wint op de server'. */
    @Test fun `a change carries at (made) and sent (sent)`() = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        server.offline = true
        val made = rig.now
        rig.repo.editTask("a") { put("title", str("Later")) }
        rig.now += 90_000
        server.offline = false
        rig.repo.refresh()
        val body = transport.requests.last { it.method == "PATCH" }.json()
        assertEquals(IsoTime.format(made), body.text("at"))
        assertEquals(IsoTime.format(rig.now), body.text("sent"))
        assertEquals("Later", body.text("title"))
    }

    /** Mirrors store.test.ts 'een lichte wijziging (titel) haalt geen takenlijst op: het antwoord van de server gaat in de taak'. */
    @Test fun `a light change fetches no task list, the server's answer goes into the task`() = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        transport.clear()
        // The server fills in something of its own in its answer.
        server.intercept = { r -> if (r.method == "PATCH") json(task("a", "title" to str("New"), "updated_at" to str("server-time")).toString()) else null }
        rig.repo.editTask("a") { put("title", str("New")) }
        assertEquals(listOf("PATCH /api/tasks/a"), transport.lines())
        val a = rig.open().single()
        assertEquals("New", a.title)
        assertEquals("server-time", a.json.text("updated_at"))
    }

    /** Mirrors store.test.ts 'mislukt een lichte wijziging, dan toch de hele takenlijst'. */
    @Test fun `when a light change fails the whole task list is fetched after all`() = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        transport.clear()
        server.intercept = { r -> if (r.method == "PATCH") refusal(400, "err.title_required") else null }
        rig.repo.editTask("a") { put("title", str("")) }
        assertTrue("GET /api/tasks" in transport.lines())
        // The screen shows what the server has again.
        assertEquals("a", rig.open().single().title)
    }

    /** A new task in a list the server did not give yet: the lists are fetched for its id (`partsFor` in store.js). */
    @Test fun `a new task in a new list fetches the lists but not the tasks`() = runBlocking {
        rig.repo.refresh()
        transport.clear()
        rig.repo.addTask("Paint", list = "Home")
        assertEquals(listOf("POST /api/tasks", "GET /api/lists"), transport.lines())
        assertEquals(listOf("Inbox", "Home"), rig.repo.lists.first().map { it.name })
        assertEquals("list-Home", rig.repo.lists.first().last().id)
    }

    // ---------- the server says no ----------

    /** Mirrors store-opzij.test.ts 'een geweigerde nieuwe taak (4xx): één melding, de subtaak eronder vervalt stil' (here: kept aside, the queue goes on). */
    @Test fun `a refused change is set aside with the server's key and the queue goes on`() = runBlocking {
        server.put(task("a"), task("b"))
        rig.repo.refresh()
        server.offline = true
        rig.repo.editTask("a") { put("list", str("x".repeat(300))) }
        rig.repo.editTask("b") { put("title", str("Fine")) }
        server.offline = false
        server.intercept = { r -> if (r.line() == "PATCH /api/tasks/a") refusal(400, "err.too_long", "List name is too long") else null }
        assertEquals(SyncResult.Ok, rig.repo.refresh())

        val state = rig.state()
        assertEquals(0, state.waiting)
        val aside = state.aside.single()
        assertEquals(OpType.UPDATE, aside.type)
        assertEquals("a", aside.taskId)
        assertEquals("a", aside.title)
        assertEquals(400, aside.status)
        assertEquals("err.too_long", aside.errorKey)
        assertEquals("List name is too long", aside.message)
        // The change after it arrived, and the screen shows the server's state of the refused one.
        assertEquals("Fine", server.title("b"))
        assertEquals("Inbox", rig.open().first { it.id == "a" }.list)
    }

    @Test fun `a change that was set aside can be tried again or dropped`() = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        server.intercept = { r -> if (r.method == "PATCH") refusal(403, "err.forbidden") else null }
        rig.repo.editTask("a") { put("title", str("Again")) }
        val seq = rig.state().aside.single().seq
        assertEquals("a", rig.open().single().title)

        server.intercept = { null }
        rig.repo.retryAside(seq)
        assertEquals(emptyList<AsideChange>(), rig.state().aside)
        assertEquals("Again", server.title("a"))
        assertEquals("Again", rig.open().single().title)
        // As a new change at the end of the line: a higher number than the one that was refused.
        assertTrue(transport.requests.last { it.method == "PATCH" }.headers.getValue("x-tick-op").endsWith(":${seq + 1}"))

        server.intercept = { r -> if (r.method == "PATCH") refusal(403, "err.forbidden") else null }
        rig.repo.editTask("a") { put("title", str("No")) }
        rig.repo.dropAside(rig.state().aside.single().seq)
        assertEquals(SyncState(lastSync = rig.state().lastSync), rig.state())
    }

    /** Mirrors test/offline.test.ts 'een wijziging op een elders verwijderde taak geeft 404' + store.js ("404: … vervalt de wijziging stil"). */
    @Test fun `a change to a task that was deleted elsewhere lapses without a word`() = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        server.tasks.clear()
        rig.repo.editTask("a") { put("title", str("Too late")) }
        val state = rig.state()
        assertEquals(0, state.waiting)
        assertEquals(emptyList<AsideChange>(), state.aside)
        assertNull(state.errorKey)
        assertEquals(emptyList<String>(), rig.titles())
    }

    /** Mirrors store-opzij.test.ts 'een opzijgezette nieuwe taak: wijzigingen en subtaken die erop volgen, vervallen zonder eigen melding' (here: they stay with it). */
    @Test fun `changes to a new task that was refused stay with it and come back when it is tried again`() = runBlocking {
        rig.repo.refresh()
        server.offline = true
        val id = rig.repo.addTask("Parent")!!
        rig.repo.editTask(id) { put("title", str("Parent 2")) }
        val kid = rig.repo.addTask("Kid", parentId = id)!!
        server.offline = false
        server.intercept = { r -> if (r.method == "POST" && r.body!!.contains("\"Parent\"")) refusal(400, "err.too_many_tasks") else null }
        rig.repo.refresh()
        assertEquals(listOf(OpType.CREATE, OpType.UPDATE, OpType.CREATE), rig.state().aside.map { it.type })
        assertEquals(emptyList<String>(), rig.titles())

        server.intercept = { null }
        rig.repo.retryAside(rig.state().aside.first().seq)
        assertEquals(emptyList<AsideChange>(), rig.state().aside)
        assertEquals("Parent 2", server.title(id))
        assertEquals(id, server.tasks.getValue(kid).text("parent_id"))
    }

    /** Mirrors store-opzij.test.ts 'telt pogingen; pas na 5 keer én 10 minuten (en de server werkt verder) gaat hij opzij, met een melding met de taaknaam, en de rest gaat door'. */
    @Test fun `a change the server keeps failing on is set aside after 5 tries and 10 minutes, when the server works otherwise`() = runBlocking {
        server.put(task("a"), task("b"))
        rig.repo.refresh()
        server.intercept = { r -> if (r.line() == "PATCH /api/tasks/a") HttpResponse(500, """{"error":"broken"}""") else null }
        rig.repo.editTask("a") { put("pinned", bool(true)) }
        rig.repo.editTask("b") { put("title", str("Waits behind a")) }
        // Tried once by now; the second change waits behind it.
        assertEquals(2, rig.state().waiting)
        assertEquals(SyncState.LOAD_FAILED, rig.state().errorKey)
        assertEquals("b", server.title("b"))

        repeat(SyncEngine.SET_ASIDE_ATTEMPTS - 1) {
            rig.now += 60_000
            assertEquals(SyncResult.Failed(SyncState.LOAD_FAILED), rig.repo.refresh())
        }
        // Five tries, but the first failure is not ten minutes ago.
        assertEquals(SyncEngine.SET_ASIDE_ATTEMPTS, rig.store.read { it.ops() }.first().attempts)
        assertEquals(emptyList<AsideChange>(), rig.state().aside)

        rig.now += SyncEngine.SET_ASIDE_AFTER_MS
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        val aside = rig.state().aside.single()
        assertEquals("a", aside.title)
        assertEquals(500, aside.status)
        assertEquals("Waits behind a", server.title("b"))
        assertEquals(0, rig.state().waiting)
        // The local change is no longer shown: the server never got it.
        assertFalse(rig.open().first { it.id == "a" }.pinned)
    }

    /** A wifi that wants a login, a proxy, a firewall: it answers for the whole address, and nothing of it is Tick's word. */
    @Test fun `an answer from something in between neither drops a change nor sets it aside, and does not log out`() = runBlocking {
        server.put(task("a"), task("b"))
        rig.repo.refresh()
        server.offline = true
        rig.repo.editTask("a") { put("title", str("Kept")) }
        rig.repo.setDone("b")
        val fresh = rig.repo.addTask("New")!!
        server.offline = false
        for ((status, body) in listOf(200 to "<html>Log in</html>", 200 to "ok", 401 to "<html>Log in</html>", 403 to "Forbidden", 404 to "<html>Not found</html>", 302 to "")) {
            server.intercept = { HttpResponse(status, body) }
            repeat(SyncEngine.SET_ASIDE_ATTEMPTS + 1) {
                rig.now += 5 * 60_000
                assertEquals("$status $body", SyncResult.Failed(SyncState.LOAD_FAILED), rig.repo.refresh())
            }
            assertEquals("$status $body", 3, rig.state().waiting)
            assertEquals("$status $body", emptyList<AsideChange>(), rig.state().aside)
        }
        assertEquals(setOf("Kept", "New"), rig.titles().toSet())

        server.intercept = { null }
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertEquals(0, rig.state().waiting)
        assertEquals("Kept", server.title("a"))
        assertEquals("New", server.title(fresh))
        assertTrue(server.tasks.getValue("b").flag("done") == true)
    }

    /** A firewall that stumbles over the words of one task: that one is kept, and does not hold up the rest for ever. */
    @Test fun `one change that something in between keeps refusing is set aside in the end, and the rest goes on`() = runBlocking {
        for (status in listOf(403, 404)) {
            val rig = Rig()
            val server = rig.server
            server.put(task("a"), task("b"))
            rig.repo.refresh()
            server.intercept = { r -> if (r.line() == "PATCH /api/tasks/a") HttpResponse(status, "<html>Blocked</html>") else null }
            rig.repo.editTask("a") { put("title", str("drop table")) }
            rig.repo.editTask("b") { put("title", str("Behind it")) }
            assertEquals("tried once, both wait", 2, rig.state().waiting)
            repeat(SyncEngine.SET_ASIDE_ATTEMPTS) {
                rig.now += SyncEngine.SET_ASIDE_AFTER_MS / 4
                rig.repo.refresh()
            }
            val aside = rig.state().aside.single()
            assertEquals("kept, to be tried again", "a" to status, aside.taskId to aside.status)
            assertEquals("Behind it", server.title("b"))
            assertEquals(0, rig.state().waiting)
        }
    }

    /** Mirrors store-verlies.test.ts 'tijdelijke weigering': 408, 425 and 429, whoever says it, say nothing about the change. */
    @Test fun `too busy or too slow never counts against a change, and the next good round sends all in order`() = runBlocking {
        for (answer in listOf(refusal(429, "err.too_many_attempts"), HttpResponse(429, ""), HttpResponse(408, "<html>Slow</html>"), HttpResponse(425, ""))) {
            val rig = Rig()
            val server = rig.server
            server.put(task("a"), task("b"))
            rig.repo.refresh()
            server.intercept = { r -> if (r.method == "PATCH") answer else null }
            rig.repo.editTask("a") { put("title", str("1")) }
            rig.repo.editTask("b") { put("title", str("2")) }
            repeat(2 * SyncEngine.SET_ASIDE_ATTEMPTS) {
                rig.now += SyncEngine.SET_ASIDE_AFTER_MS
                rig.repo.refresh()
            }
            assertEquals("$answer", 2 to emptyList<AsideChange>(), rig.state().let { it.waiting to it.aside })
            server.intercept = { null }
            assertEquals(SyncResult.Ok, rig.repo.refresh())
            assertEquals(listOf("1", "2"), listOf(server.title("a"), server.title("b")))
        }
    }

    /** Mirrors store-opzij.test.ts 'server helemaal plat, een uur lang: niets gaat opzij en er komt geen opzij-melding; de wijzigingen wachten'. */
    @Test fun `with the whole server down nothing is set aside, however long`() = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        server.intercept = { HttpResponse(503, "down") }
        rig.repo.editTask("a") { put("title", str("Patience")) }
        repeat(12) {
            rig.now += 5 * 60_000
            rig.repo.refresh()
        }
        assertEquals(emptyList<AsideChange>(), rig.state().aside)
        assertEquals(1, rig.state().waiting)
        assertEquals("Patience", rig.open().single().title)

        server.intercept = { null }
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertEquals("Patience", server.title("a"))
    }

    /** Mirrors store.js loadOnce ("queued.forEach(applyLocal): wat de server nog niet heeft, bijvoorbeeld na een serverfout"). */
    @Test fun `a fresh list from the server keeps the changes that still wait on top`() = runBlocking {
        server.put(task("a"), task("b"))
        rig.repo.refresh()
        server.intercept = { r -> if (r.method != "GET") HttpResponse(500, "") else null }
        rig.repo.editTask("a") { put("title", str("Mine")) }
        val fresh = rig.repo.addTask("New here")!!
        rig.repo.setDone("b")
        rig.repo.deleteTask(fresh)
        // Elsewhere, meanwhile:
        server.put(task("c"), task("b", "title" to str("b, renamed elsewhere")))
        rig.repo.refresh()

        assertEquals(setOf("Mine", "c"), rig.titles().toSet())
        assertEquals(listOf("b, renamed elsewhere"), rig.done().map { it.title })
        assertEquals(4, rig.state().waiting)
        assertNull("the deleted new task is not shown", rig.open().firstOrNull { it.id == fresh })
    }

    /** Mirrors store-robust.test.ts 'de taak die intussen uit de open lijst verdween, komt terug als open taak'. */
    @Test fun `undoing a tick after a refresh brings the task back as an open task`() = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        rig.repo.setDone("a")
        rig.repo.refresh()
        assertEquals(emptyList<String>(), rig.titles())
        rig.repo.undoDone("a")
        assertEquals(listOf("a"), rig.titles())
        assertEquals(false, server.tasks.getValue("a").flag("done"))
    }

    // ---------- delete and restore ----------

    @Test fun `delete goes to the trash, restore brings back the task with its subtasks`() = runBlocking {
        server.put(task("a"), task("k", "parent_id" to str("a")), task("z"))
        rig.repo.refresh()
        rig.repo.deleteTask("a")
        assertEquals(listOf("z"), rig.titles())
        assertNotNull(server.tasks.getValue("a").text("deleted_at"))
        assertNotNull(server.tasks.getValue("k").text("deleted_at"))
        // A round later the phone still has it (hidden), so restoring is instant.
        rig.repo.refresh()
        assertTrue(rig.repo.task("a")!!.deleted)

        server.offline = true
        rig.repo.restoreTask("a")
        assertEquals(setOf("a", "k", "z"), rig.titles().toSet())
        server.offline = false
        rig.repo.refresh()
        assertNull(server.tasks.getValue("a").text("deleted_at"))
        assertEquals(setOf("a", "k", "z"), rig.titles().toSet())
        // (The restore was also tried once while offline.)
        assertEquals(listOf("DELETE /api/tasks/a", "POST /api/tasks/a/restore"), transport.writes().distinct())
    }

    // ---------- 401 ----------

    /** Mirrors Outbox.java (401 = STOP, the key is gone) and store-opzij.test.ts 'een 401 telt ook niet'. */
    @Test fun `401 stops everything and forgets the account, but not what was never sent`() = runBlocking {
        server.put(task("a"))
        rig.repo.refresh()
        server.offline = true
        rig.repo.editTask("a") { put("title", str("Never sent")) }
        server.offline = false
        server.token = "tick_another"
        assertEquals(SyncResult.Unauthorized, rig.repo.refresh())

        assertEquals(AccountState.LoggedOut("https://tick.test"), rig.repo.account.value)
        assertNull(rig.accounts.load())
        assertEquals("the address stays", "https://tick.test", rig.accounts.base())
        assertEquals(emptyList<String>(), rig.titles())
        assertEquals("kept for the same person (LoginAgainTest)", 1, rig.state().unsent)
        assertEquals(null, rig.state().lastSync)
        assertEquals(null, rig.store.read { it.meta(Meta.CONFIG) })
        assertEquals(listOf(true, false), rig.accountEvents)
        // Nothing more is sent.
        transport.clear()
        assertEquals(SyncResult.NoAccount, rig.repo.refresh())
        assertEquals(emptyList<String>(), transport.lines())
    }

    @Test fun `a 401 on a plain fetch forgets the account too`() = runBlocking {
        server.token = "tick_another"
        assertEquals(SyncResult.Unauthorized, rig.engine.sync(Parts.TASKS))
        assertNull(rig.accounts.load())
    }

    // ---------- waiting after a failure ----------

    /** Mirrors Outbox.java BACKOFF_MS: after a failure the rounds nobody asked for wait, 30 s and doubling; the user's refresh goes through. */
    @Test fun `after a failed round automatic rounds wait, a refresh by the user does not`() = runBlocking {
        server.offline = true
        assertEquals(SyncResult.Offline, rig.engine.sync(Parts.ALL))
        transport.clear()
        assertEquals(SyncResult.Skipped, rig.engine.sync(Parts.ALL))
        rig.now += SyncEngine.BACKOFF_MS - 1
        assertEquals(SyncResult.Skipped, rig.engine.sync(Parts.ALL))
        assertEquals(emptyList<String>(), transport.lines())
        rig.now += 1
        assertEquals(SyncResult.Offline, rig.engine.sync(Parts.ALL))
        // The second failure doubles the wait.
        rig.now += SyncEngine.BACKOFF_MS
        assertEquals(SyncResult.Skipped, rig.engine.sync(Parts.ALL))
        assertEquals(SyncResult.Offline, rig.repo.refresh())

        // The network is back: no more waiting.
        server.offline = false
        assertTrue(rig.engine.wantsNetwork)
        rig.engine.networkBack()
        assertEquals(SyncResult.Ok, rig.engine.sync(Parts.ALL))
        assertFalse(rig.engine.wantsNetwork)
    }

    @Test fun `a clock that is set back does not hold up the rounds, nor the server's settings`() = runBlocking {
        val day = 24 * 60 * 60_000L
        rig.now += day // the clock is ahead
        assertEquals(SyncResult.Ok, rig.engine.sync(Parts.ALL))
        server.offline = true
        assertEquals(SyncResult.Offline, rig.engine.sync(Parts.ALL))
        assertEquals(SyncResult.Skipped, rig.engine.sync(Parts.ALL))
        server.offline = false
        transport.clear()
        rig.now += SyncEngine.BACKOFF_MS - day // put right
        assertEquals(SyncResult.Ok, rig.engine.sync(Parts.ALL))
        assertTrue(transport.lines().toString(), "GET /api/config" in transport.lines())
    }

    /** Mirrors store.test.ts 'een mislukte ronde houdt de volgende rondes niet tegen'. */
    @Test fun `a failed round does not hold up the next ones`() = runBlocking {
        server.put(task("a"))
        server.intercept = { HttpResponse(500, "") }
        assertEquals(SyncResult.Failed(SyncState.LOAD_FAILED), rig.repo.refresh())
        assertEquals(SyncState.LOAD_FAILED, rig.state().errorKey)
        server.intercept = { null }
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertNull(rig.state().errorKey)
        assertEquals(listOf("a"), rig.titles())
    }

    @Test fun `changes that could not be sent ask for the flush job`() = runBlocking {
        var asked = 0
        rig.engine.onWaiting = { asked++ }
        server.offline = true
        rig.repo.refresh()
        assertEquals("nothing waits: no job", 0, asked)
        rig.repo.addTask("Milk")
        assertEquals("held back: the round was skipped, but the change does not wait for nothing", 1, asked)
        rig.repo.refresh()
        assertEquals(2, asked)
    }

    @Test fun `a change counts as on its way until its round is over, however that goes`() = runBlocking {
        val seen = ArrayList<Pair<Int, Int>>()
        server.intercept = { request ->
            if (request.method != "GET") seen += rig.sending to runBlocking { rig.store.read { it.ops().size } }
            null
        }
        rig.repo.addTask("Milk")
        assertEquals("while it is sent, and in the store by then", listOf(1 to 1), seen)
        assertEquals(0, rig.sending)
        server.offline = true
        rig.repo.addTask("Bread")
        assertEquals("not sent: the flush job has it now", 0, rig.sending)
    }

    @Test fun `what an ended process left is sent, and nothing is asked when there is nothing`() = runBlocking {
        server.offline = true
        rig.repo.addTask("Milk")
        server.offline = false
        rig.now += SyncEngine.BACKOFF_MS
        rig.transport.requests.clear()
        rig.engine.sendWaiting()
        assertEquals(1, rig.transport.requests.count { it.method == "POST" })
        rig.transport.requests.clear()
        rig.engine.sendWaiting()
        assertEquals(0, rig.transport.requests.size)
    }

    // Not in store.js (there a failing IndexedDB only costs the offline copy): on the phone the database is all there
    // is, and it failing (full, damaged) must not take the app down.
    @Test fun `a round in which the phone's own storage fails ends as failed, and the next one works`() = runBlocking {
        lateinit var disk: FlakyStore
        val rig = Rig(wrap = { inner -> FlakyStore(inner).also { disk = it } })
        rig.server.put(task("a"))
        disk.broken = true
        assertEquals(SyncResult.Failed(SyncState.LOAD_FAILED), rig.engine.sync())
        assertEquals(SyncState.LOAD_FAILED, rig.state().errorKey)
        assertEquals("the kind of error, not what was stored", "IllegalStateException", rig.state().errorMessage)
        assertFalse(rig.state().syncing)
        assertEquals("held back like any failed round", SyncResult.Skipped, rig.engine.sync())

        disk.broken = false
        assertEquals(SyncResult.Ok, rig.repo.refresh())
        assertNull(rig.state().errorKey)
        assertEquals(listOf("a"), rig.open().map { it.id })
    }

    // ---------- one round at a time ----------

    /**
     * Mirrors store.test.ts 'drie snelle zware wijzigingen geven hoogstens twee keer GET /api/tasks, en alle PATCHes
     * gaan mee' and store-volgorde.test.ts 'versturen gebeurt onder het slot tick-outbox …': never two rounds at once,
     * and everyone who asks during a round shares one round after it.
     */
    @Test fun `never two rounds at once, and those who ask meanwhile share one round after`() = runBlocking {
        val store = MemoryStore()
        val accounts = MemoryAccountStore(Rig.ACCOUNT)
        val sessions = Sessions(accounts)
        val running = AtomicInteger()
        val most = AtomicInteger()
        val firstStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val transport = FakeTransport { r ->
            if (r.url.endsWith("/api/tasks")) {
                most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
                firstStarted.countDown()
                release.await(5, TimeUnit.SECONDS)
                running.decrementAndGet()
            }
            json("[]")
        }
        val engine = SyncEngine(Api(transport), sessions, store)
        val first = async(Dispatchers.IO) { engine.sync(Parts.TASKS) }
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS))
        val others = (1..5).map { async(Dispatchers.IO) { engine.sync(Parts.TASKS) } }
        Thread.sleep(100) // let them all reach the door
        release.countDown()
        assertEquals(SyncResult.Ok, first.await())
        assertEquals(List(5) { SyncResult.Ok }, others.awaitAll())
        assertEquals(1, most.get())
        assertEquals("the first round, and one for everyone who came during it", 2, transport.lines().count { it == "GET /api/tasks" })
    }

    /** Mirrors store.test.ts 'de verzoeken van één ronde starten tegelijk'. */
    @Test fun `the requests of one round start together`() = runBlocking {
        val together = CountDownLatch(3)
        val transport = FakeTransport { r ->
            if (r.method == "GET" && !r.url.contains("config")) {
                together.countDown()
                // Each waits for the others: only works when they were started side by side.
                assertTrue(together.await(5, TimeUnit.SECONDS))
            }
            json("[]")
        }
        val engine = SyncEngine(Api(transport), Sessions(MemoryAccountStore(Rig.ACCOUNT)), MemoryStore())
        assertEquals(SyncResult.Ok, engine.sync(Parts.CHANGED))
    }

    // ---------- whose data ----------

    /** Mirrors store.test.ts 'een andere gebruiker dan in de cache: cache en outbox eerst wissen'. */
    @Test fun `a database that holds another account's data is emptied before the first round`() = runBlocking {
        rig.store.write { tx ->
            tx.setMeta(Meta.OWNER, "https://tick.test|someone-else")
            tx.putTask(task("theirs").asTask())
            tx.addOp(OutboxOp(type = OpType.DELETE, taskId = "theirs", at = 1))
        }
        server.put(task("mine"))
        rig.repo.refresh()
        assertEquals(listOf("mine"), rig.titles())
        assertEquals(emptyList<String>(), transport.writes())
        assertEquals("https://tick.test|u1", rig.store.read { it.meta(Meta.OWNER) })
    }
}
