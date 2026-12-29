package nl.detussenpartij.tick.core.account

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.data.TrashState
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.notify.PushAddress
import nl.detussenpartij.tick.core.notify.PushKeys
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.sharing.SharingState
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.uuid
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Every kind of work of the data layer, while somebody else logs in at **every** place where that can matter: before
 * it does anything (its mark was taken), at each of its writes, and at each of its requests (just before the answer
 * comes, and with a 401 as the answer). A run counts those places; the test does the work again for each of them, on
 * one thread, so nothing depends on timing.
 *
 * Whatever the place: no request goes out with the old key any more, and what the phone holds of the new person (a
 * task, a change that was not sent, the settings) is exactly what it was. New work belongs in [jobs].
 */
class SessionSweepTest {
    private val dir: File = Files.createTempDirectory("tick-sweep").toFile()
    private val file = File(dir, "a.txt").also { it.writeText("hello") }

    /** Several calls that are one piece of work, as a screen's thread or a button of a notification does them. */
    private fun together(job: suspend Rig.() -> Unit): suspend Rig.() -> Unit = { repo.forLogin { job() } }

    private val jobs: Map<String, suspend Rig.() -> Unit> = linkedMapOf(
        "a round" to { engine.sync(Parts.ALL, byUser = true) },
        "a round with changes waiting" to together {
            server.offline = true
            repo.addTask("One")
            repo.addTask("Two")
            server.offline = false
            engine.sync(Parts.ALL, byUser = true)
        },
        "a round the server refuses a change in" to together {
            server.offline = true
            repo.editTask("a") { put("title", "") }
            server.offline = false
            refuse += "PATCH /api/tasks/a"
            engine.sync(Parts.ALL, byUser = true)
            repo.syncState.first().aside.forEach { repo.retryAside(it.seq) }
            repo.syncState.first().aside.forEach { repo.dropAside(it.seq) }
        },
        "refresh" to { repo.refresh() },
        "a new task" to { repo.addTask("Three", list = "Home") },
        "ticking and taking it back" to together { repo.setDone("a"); repo.undoDone("a") },
        "editing" to { repo.editTask("a") { put("title", "Other") } },
        "deleting and restoring" to together { repo.deleteTask("a"); repo.restoreTask("a") },
        "order, pin and list" to together { repo.moveToList("a", "Home"); repo.setPosition("a", 7.0); repo.setPinned("a", true) },
        "lists" to together { repo.createList("Garden"); repo.renameList("Garden", "Yard"); repo.deleteList("Yard", withTasks = true) },
        "ticking for the time that was shown" to { repo.setDone("a", "2030-01-07T09:00:00.000Z") },
        "snooze" to { repo.snooze("a") },
        "snooze for the time that was shown" to { repo.snooze("a", 60, "2030-01-07T09:00:00.000Z") },
        "clearing done tasks" to { repo.clearDone("Inbox", listOf("d")) },
        "counting the done tasks of a list" to { repo.completedIn("Inbox") },
        "a list that belongs to somebody else now" to together {
            server.withPoints()
            repo.refresh()
            repo.addTask("Three", list = "Home")
            server.offline = true
            repo.addTask("Four", list = "Home")
            server.drop("Home")
            server.shared += "Home"
            server.offline = false
            repo.refresh()
            repo.toldListTaken(repo.listsTaken.first())
        },
        "splitting a task with AI" to together { repo.ai.split("a"); repo.ai.keepSplit("a", repo.ai.splits.value["a"]?.copy(left = 3)); repo.ai.keepSplit("a", null) },
        "clearer titles" to together { repo.ai.titles("a"); repo.ai.keepIdeas("a", repo.ai.ideas.value["a"]?.copy(own = "Own")); repo.ai.clear("a") },
        "sorting the old tasks" to { repo.ai.sort() },
        "the AI budget of today" to { repo.ai.loadUsage() },
        "the trash" to { repo.loadTrash() },
        "restoring from the trash" to { repo.restoreFromTrash("gone") },
        "restoring from the trash what this phone deleted" to together { repo.deleteTask("a"); repo.restoreFromTrash("a") },
        "purging" to { repo.purgeTask("gone") },
        "emptying the trash" to { repo.emptyTrash(listOf("gone")) },
        "searching done tasks" to { repo.searchDone("x") },
        "calendars" to { repo.calendars.refresh() },
        "calendars without renewing" to { repo.calendars.refresh(renew = false) },
        "a free appointment" to { repo.calendars.setFree("Stand-up", true) },
        "places" to { repo.places.load() },
        "a new place" to { repo.places.save(Spot("Home", 52.0, 5.0, 100)) },
        "renaming a place" to { repo.places.rename("p1", "Work") },
        "removing a place" to { repo.places.delete("p1") },
        "searching an address" to { repo.places.search("Main street") },
        "conditions" to { repo.conditions.refresh() },
        "all at once" to { repo.conditions.setAll("a", true) },
        "triggers" to { repo.triggers.refresh() },
        "choosing triggers" to { repo.triggers.link("a", listOf("t1")) },
        "sharing" to { repo.sharing.refresh() },
        "inviting" to { repo.sharing.invite("a", "user_id" to "u3") },
        "accepting an invitation" to { repo.sharing.accept("i1") },
        "sharing a list" to { repo.sharing.shareList("Inbox", "user_id" to "u3") },
        "leaving a list" to { repo.sharing.leaveList("sl1") },
        "claiming" to { repo.sharing.claim("a", true) },
        "tidy up" to together { repo.review.markReviewed("a"); repo.review.setListIncluded("l1", false); repo.review.saveDays(newDays = 3) },
        "an upload" to { repo.attachments.upload("a", file, "a.txt", "text/plain") },
        "a batch of uploads" to {
            repo.attachments.batch {
                repeat(3) { repo.attachments.like("a", "a.txt", 1); repo.attachments.upload("a", file, "a.txt", "text/plain") }
                repo.attachments.refresh()
            }
        },
        "removing an attachment" to { repo.attachments.delete("a", "att") },
        "fetching an attachment" to { repo.attachments.download("att", File(dir, "b.txt")) },
        "a picture of the party" to { repo.fetchFile("/feest/x.webp", File(dir, "c.webp"), 100) },
        "the settings of the account" to { repo.settings.load() },
        "changing a setting" to { repo.settings.setDriveMode(false) },
        "another time zone" to { repo.settings.setTimeZone("Europe/Lisbon") },
        "news seen" to { repo.settings.setNewsSeen("2030-01-07") },
        "devices" to { repo.devices.load() },
        "a button of a notification" to { repo.forLogin { repo.post("/api/tasks/a/tomorrow"); repo.refresh() } },
        "a web page" to { repo.webLink("/admin") },
        "the push address" to { repo.registerPush(PushAddress("token-1"), "nl.example.next", "nl") },
        "taking the push address back" to together { repo.registerPush(PushAddress("token-1"), "nl.example.next", "nl"); repo.unregisterPush() },
        "a recording" to { engine.upload("/api/voice", "audio/mp4", ByteArray(3), 100, 100) },
        "a report of this phone" to { engine.call("POST", "/api/device") },
    )

    private val refuse = HashSet<String>()

    /** What a Tick with everything on it answers. */
    private fun answer(r: HttpRequest): HttpResponse? {
        val line = r.line()
        val path = line.substringAfter(' ').substringBefore('?')
        return when {
            r.method + " " + path in refuse -> refusal(400, "err.title")
            path.startsWith("/api/calendar/") -> json("""{"feeds":[{"id":"f1","name":"Work","color":1}],"events":[],"freeTitles":["Stand-up"]}""")
            line == "GET /api/places" -> json("""[{"id":"p1","name":"Home","lat":52,"lng":5,"radius":100}]""")
            path.startsWith("/api/places") -> json("""{"ok":true}""")
            path == "/api/geocode" -> json("[]")
            line == "GET /api/condall" -> json("""{"tasks":["a"],"held":{},"app":true}""")
            line == "GET /api/hatrigger" -> json("""{"triggers":[{"id":"t1","name":"Washer"}],"tasks":{}}""")
            path.startsWith("/api/hatrigger/") -> json("""{"link":{"ids":["t1"]}}""")
            line == "GET /api/shares/people" -> json("""[{"id":"u3","name":"Sanne"}]""")
            line == "GET /api/shares/incoming" || line == "GET /api/shared-lists/incoming" -> json("[]")
            line == "GET /api/settings" -> json("""{"timeZone":"Europe/Amsterdam","reminderTime":"09:00","dayReset":"04:00","weekStart":"mon","celebration":"confetti","driveMode":true,"tickmanager":true}""")
            line == "GET /api/tasks" || line == "GET /api/lists" || line == "GET /api/config" || line == "GET /config.js" -> null
            path == "/api/tasks" || path == "/api/tasks/a" || path == "/api/tasks/gone" || path == "/api/tasks/gone/restore" -> null
            path == "/api/lists/clear-done" || path == "/api/trash/empty" || path == "/api/lists" || path.startsWith("/api/lists/") -> null
            path.endsWith("/attachments") -> json("""{"id":"att","name":"a.txt","mime":"text/plain","size":5}""", 201)
            path == "/api/app/weblogin" -> json("""{"link":"/app/in#x"}""")
            path == "/api/devices" -> json("""{"browsers":[],"keys":[]}""")
            r.headers.containsKey("Authorization") -> json("""{"ok":true}""")
            else -> null
        }
    }

    private val alex = Account("https://tick.test", "tick_alex", "u2")

    /** What the phone holds; for the new person that may not change. */
    private data class Held(val tasks: List<Task>, val ops: List<OutboxOp>, val lists: Int, val meta: List<String?>)

    private suspend fun Rig.held(): Held = store.read { tx ->
        Held(tx.allTasks(), tx.ops(), tx.lists().size, META.map(tx::meta))
    }

    private inner class Run(private val at: Int, private val refused: Boolean) {
        val rig = Rig(Rig.ACCOUNT.copy(kind = Account.KIND_APP))
        var places = 0
        var bad = ArrayList<String>()
        private var counting = false
        private var ready: Held? = null
        private val theirs = Owner.of(alex) to PushKeys(ByteArray(32), ByteArray(65), ByteArray(16))

        private fun place() {
            if (!counting || ready != null) return
            if (places++ == at) switch()
        }

        fun switch() {
            check(ready == null)
            counting = false
            runBlocking {
                rig.sessions.end(mayReturn = false)
                rig.store.wipe(owner = Owner.of(alex))
                rig.pushKeys.clear()
                rig.sessions.begin(alex)
                rig.pushKeyStore.held = theirs
                rig.store.write { tx ->
                    val theirs = task(uuid(900), "title" to str("Of Alex"), "user_id" to str("u2"))
                    tx.putTask(theirs.asTask())
                    // The same ids can exist for both: a task they share.
                    tx.putTask(task("a", "title" to str("As Alex has it"), "user_id" to str("u2")).asTask())
                    tx.addOp(OutboxOp(type = OpType.UPDATE, taskId = uuid(900), body = """{"title":"Of Alex"}""", at = rig.now, title = "Of Alex"))
                    tx.setMeta(Meta.WEB_CONFIG, """{"userId":"u2","userName":"Alex","weekStart":"sun"}""")
                    tx.setMeta(Meta.PUSH, "token-1\nof Alex")
                    tx.setMeta(Meta.DEVICE, "phone-of-alex")
                }
                ready = rig.held()
            }
        }

        suspend fun go(job: suspend Rig.() -> Unit, pinnedOnly: Boolean = false) {
            refuse.clear()
            rig.server.put(task("a"), task("b", "done" to JsonPrimitive(true), "done_at" to str("2030-01-06T10:00:00.000Z")), task("gone", "deleted_at" to str("2030-01-06T10:00:00.000Z"), "location" to JsonNull))
            rig.server.intercept = ::answer
            rig.repo.load()
            rig.repo.refresh()
            val server = rig.transport.handler
            rig.transport.handler = { r ->
                val key = r.headers["Authorization"]
                if (ready != null) {
                    if (key == "Bearer tick_test") bad += "with the old key: " + r.line()
                    // Alex is somewhere without a connection: their own rounds change nothing either.
                    throw IOException("no network")
                }
                val res = server(r)
                place()
                if (ready != null && refused) refusal(401, "err.unauthorized") else res
            }
            rig.store.beforeWrite = ::place
            counting = true
            if (pinnedOnly) {
                val mark = rig.sessions.current()!!
                switch()
                withContext(mark) { rig.job() }
            } else {
                rig.job()
            }
            counting = false
            rig.store.beforeWrite = {}
        }

        suspend fun problems(): List<String> {
            val before = ready ?: return bad
            val after = rig.held()
            if (after.tasks != before.tasks) bad += "the tasks of the new person changed: ${after.tasks.map { it.raw }}"
            if (after.ops != before.ops) bad += "the changes of the new person that were not sent changed: ${after.ops}"
            if (after.lists != before.lists) bad += "lists came"
            if (rig.pushKeyStore.held !== theirs) bad += "the keys for pushes of the new person changed"
            META.indices.filter { after.meta[it] != before.meta[it] }.forEach { bad += "${META[it]} was ${before.meta[it]}, is ${after.meta[it]}" }
            if (rig.sessions.current()?.userId != "u2") bad += "the new login is gone"
            if (rig.repo.trash.value != TrashState()) bad += "the trash of the old person is there"
            if (rig.repo.calendars.lastLoad.value != null) bad += "the calendar speaks of the old person"
            if (rig.repo.calendars.state.first() != CalendarState.NONE) bad += "appointments of the old person"
            if (rig.repo.sharing.state.first() != SharingState.NONE) bad += "invitations of the old person"
            if (rig.repo.syncState.first().aside.isNotEmpty()) bad += "a refused change of the old person"
            return bad
        }
    }

    @Test fun `somebody else logging in at any place of any work gets nothing of it and loses nothing by it`() = runBlocking {
        val problems = ArrayList<String>()
        var tried = 0
        for ((name, job) in jobs) {
            val start = Run(at = -1, refused = false)
            start.go(job, pinnedOnly = true)
            start.problems().forEach { problems += "$name, before it began: $it" }

            val whole = Run(at = -1, refused = false)
            whole.go(job)
            assertTrue("$name does nothing in this test", whole.places > 0)
            for (at in 0 until whole.places) for (refused in listOf(false, true)) {
                val run = Run(at, refused)
                run.go(job)
                run.problems().forEach { problems += "$name, place $at of ${whole.places}${if (refused) " (401)" else ""}: $it" }
                tried++
            }
        }
        assertEquals("", problems.distinct().take(20).joinToString("\n"))
        assertTrue("$tried places", tried > 150)
    }

    private companion object {
        val META = listOf(
            Meta.OWNER, Meta.DEVICE, Meta.LAST_SYNC, Meta.CONFIG, Meta.CONFIG_AT, Meta.WEB_CONFIG, Meta.ZONE, Meta.RESYNC, Meta.LIST_TAKEN, Meta.PUSH, Meta.PUSH_REFUSED, Meta.FIRST_SYNC, Meta.FIRST_USE, Meta.STEPS,
            "calendar", "places", "condall", "hatrigger", "sharing", "sharing.done", "settings",
        )
    }
}
