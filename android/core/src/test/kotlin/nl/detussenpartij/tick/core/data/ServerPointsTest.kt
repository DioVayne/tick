package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.sync.ListTaken
import nl.detussenpartij.tick.core.testing.Gate
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the app sends besides names when the Tick takes it (`listIds` and `seenIds` in `GET /api/config`; ARCHITECTURE.md,
 * test/listref.test.ts and test/seen.test.ts have the server's side): the fixed id of a list, and which tasks the
 * person saw. An older Tick gets exactly what it always got.
 */
class ServerPointsTest {
    private fun rig(vararg tasks: JsonObject, points: Boolean = true, lists: List<String> = emptyList(), io: Boolean = false) =
        (if (io) Rig(io = Dispatchers.IO) else Rig()).also { rig ->
            if (points) rig.server.withPoints()
            rig.server.lists += lists
            rig.server.put(*tasks)
            runBlocking { rig.repo.refresh() }
            rig.transport.clear()
        }

    private fun done(id: String, list: String = "Home", vararg more: Pair<String, kotlinx.serialization.json.JsonElement>) =
        task(id, "list" to str(list), "done" to bool(true), "done_at" to str("2030-01-06T10:00:00.000Z"), *more)

    private fun deleted(id: String, vararg more: Pair<String, kotlinx.serialization.json.JsonElement>) =
        task(id, "deleted_at" to str("2030-01-05T10:00:00.000Z"), *more)

    private suspend fun Rig.offline(work: suspend Rig.() -> Unit) {
        server.offline = true
        work()
        server.offline = false
    }

    private suspend fun Rig.back() {
        now += 60_000
        transport.clear()
        repo.refresh()
    }

    private fun Rig.sent(line: String): List<JsonObject> = transport.requests.filter { it.line() == line }.map { it.json() }
    private fun HttpRequest.json() = nl.detussenpartij.tick.core.net.TickJson.parseToJsonElement(body ?: "{}") as JsonObject
    private fun JsonObject.ids() = (get("ids") as? JsonArray)?.map { (it as JsonPrimitive).content }
    private fun Rig.list(id: String) = server.tasks.getValue(id).text("list")
    private suspend fun Rig.lists() = repo.lists.first().map { it.name }

    // ---------- R2.1: a list by its id ----------

    @Test fun `a list that was renamed elsewhere keeps the changes made offline`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")), task("b"))
        var fresh: String? = null
        rig.offline {
            fresh = repo.addTask("Paint", list = "Home")
            repo.moveToList("b", "Home")
        }
        rig.server.rename("Home", "House")
        rig.back()
        assertEquals("a new task", "House", rig.list(fresh!!))
        assertEquals("a moved one", "House", rig.list("b"))
        assertEquals("the phone has no list Home left", listOf("Inbox", "House"), rig.lists())
        assertEquals(setOf("House"), rig.open().map { it.list }.toSet())
        assertEquals(0, rig.state().waiting)
    }

    @Test fun `a new task alone is enough to notice the new name`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")))
        rig.server.rename("Home", "House")
        rig.repo.addTask("Paint", list = "Home")
        assertEquals("the other task of the list too", listOf("House", "House"), rig.open().map { it.list })
        assertEquals(listOf("Inbox", "House"), rig.lists())
    }

    @Test fun `renaming and deleting a list go by its id too`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")), task("b", "list" to str("Work")))
        rig.offline {
            repo.renameList("Home", "Our house")
            repo.deleteList("Work", withTasks = false)
        }
        rig.server.rename("Home", "House")
        rig.server.rename("Work", "Office")
        rig.server.put(task("x", "list" to str("Work")))
        rig.back()
        assertEquals("Our house", rig.list("a"))
        assertEquals("Inbox", rig.list("b"))
        assertEquals("another list that is called Work now stays", "Work", rig.list("x"))
    }

    @Test fun `a list made offline has an id of its own, and its first task goes there whatever it is called by then`() = runBlocking {
        val rig = rig()
        rig.offline {
            repo.createList("Garden")
            repo.addTask("Rake", list = "Garden")
        }
        val (list, task) = rig.store.read { it.ops() }
        val id = list.bodyJson.text("id")!!
        assertTrue(id, Regex("[0-9a-f]{12}").matches(id))
        assertEquals(id, task.bodyJson.text("list_id"))
        assertNull("the screens see a list the server does not know yet, as before", rig.repo.lists.first().single { it.name == "Garden" }.id)
        // The answer to the first request is the last thing that arrives; somebody renames the list before the rest.
        rig.server.intercept = { r -> if (r.line() == "POST /api/tasks") json("{}", 503) else null }
        rig.back()
        assertEquals(id, rig.repo.lists.first().single { it.name == "Garden" }.id)
        rig.server.intercept = { null }
        rig.server.rename("Garden", "Allotment")
        rig.back()
        assertEquals("Allotment", rig.list(task.taskId))
        assertEquals(listOf("Inbox", "Allotment"), rig.lists())
    }

    @Test fun `the server's answer decides the id of a new list, also when nothing can be fetched after it`() = runBlocking {
        val rig = rig()
        rig.offline { repo.createList("Garden") }
        rig.server.lists += "Garden" // made elsewhere meanwhile, with another id
        rig.server.idOf("Garden")
        rig.server.intercept = { r -> if (r.method == "GET") json("{}", 503) else null }
        rig.back()
        assertEquals("list-Garden", rig.store.read { it.lists() }.single { it.name == "Garden" }.id)
    }

    @Test fun `a new task whose list now belongs to others goes to Inbox with all it has, and the person hears it once`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")))
        var id = ""
        rig.offline {
            id = repo.addTask("Paint", list = "Home", more = kotlinx.serialization.json.buildJsonObject { put("description", "blue") })!!
            repo.addTask("Buy a brush", parentId = id)
        }
        rig.server.drop("Home")
        rig.server.shared += "Home"
        rig.back()
        assertEquals("Inbox", rig.list(id))
        assertEquals("blue", rig.server.tasks.getValue(id).text("description"))
        assertEquals(setOf("Inbox"), rig.open().map { it.list }.toSet())
        assertEquals("nothing is lost or left behind", 0 to 0, rig.state().let { it.waiting to it.aside.size })
        val told = rig.repo.listsTaken.first()
        assertEquals(listOf(ListTaken("Paint", "Home", made = true)), told)
        rig.repo.toldListTaken(told)
        assertEquals(emptyList<ListTaken>(), rig.repo.listsTaken.first())
    }

    @Test fun `a task that was moved there stays where it was, the rest of the change goes through`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")), task("b", "list" to str("Work")), task("c", "list" to str("Work")))
        rig.offline {
            repo.moveToList("b", "Home")
            repo.editTask("c") { put("list", "Home"); put("title", "Call Sam") }
        }
        rig.server.drop("Home")
        rig.server.shared += "Home"
        rig.back()
        assertEquals("Work" to "Work", rig.list("b") to rig.list("c"))
        assertEquals("Call Sam", rig.server.title("c"))
        assertEquals(mapOf("a" to "Inbox", "b" to "Work", "c" to "Work"), rig.open().associate { it.id to it.list })
        assertEquals(0 to 0, rig.state().let { it.waiting to it.aside.size })
        assertEquals(listOf(ListTaken("b", "Home", made = false), ListTaken("c", "Home", made = false)), rig.repo.listsTaken.first())
    }

    @Test fun `an older Tick gets the names alone, as always`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")), done("d"), deleted("t"), points = false)
        rig.repo.addTask("Paint", list = "Home")
        rig.repo.moveToList("a", "Inbox")
        rig.repo.moveToList("a", "Home")
        rig.repo.createList("Garden")
        rig.repo.renameList("Garden", "Yard")
        rig.repo.deleteList("Yard", withTasks = false)
        rig.repo.clearDone("Home", listOf("d"))
        rig.repo.emptyTrash(listOf("t"))
        rig.repo.sharing.shareList("Home", "to" to "Sam")
        val sent = rig.transport.requests.filter { it.method != "GET" }.map { it.json() }
        assertEquals(9, sent.size)
        assertEquals(emptyList<JsonObject>(), sent.filter { "list_id" in it || "ids" in it || ("id" in it && "title" !in it) })
        assertEquals("a new list", listOf("""{"name":"Garden"}"""), rig.sent("POST /api/lists").map { it.toString() })
        assertEquals("everything, as it was", listOf("{}"), rig.sent("POST /api/trash/empty").map { it.toString() })
    }

    @Test fun `changes that waited in an older version of the app go out as they are`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")), task("b"))
        rig.store.write { tx ->
            tx.addOp(OutboxOp(type = OpType.LIST_CREATE, taskId = "", body = """{"name":"Garden"}""", at = rig.now))
            tx.addOp(OutboxOp(type = OpType.UPDATE, taskId = "b", body = """{"list":"Home"}""", at = rig.now))
            tx.addOp(OutboxOp(type = OpType.UPDATE, taskId = "a", body = """{"repeat":"FREQ=DAILY"}""", at = rig.now))
            tx.addOp(OutboxOp(type = OpType.LIST_RENAME, taskId = "", body = """{"from":"Garden","to":"Yard"}""", at = rig.now))
        }
        rig.back()
        assertEquals(0 to 0, rig.state().let { it.waiting to it.aside.size })
        assertEquals("Home", rig.list("b"))
        assertEquals(listOf("Inbox", "Home", "Yard"), rig.lists())
        assertEquals(listOf("""{"name":"Garden"}"""), rig.sent("POST /api/lists").map { it.toString() })
    }

    @Test fun `after a login the server ended, the phone asks what the Tick takes before it sends a list by name`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")))
        var id = ""
        rig.offline { id = repo.addTask("Paint", list = "Home")!! }
        rig.store.write { it.setMeta(Meta.CONFIG, null) } // only the outbox was kept
        rig.server.rename("Home", "House")
        rig.server.intercept = { r -> if ("/api/config" in r.url) json("{}", 503) else null }
        rig.back()
        assertNull("no answer: the change waits", rig.server.tasks[id])
        assertEquals(1, rig.state().waiting)
        rig.server.intercept = { null }
        rig.back()
        assertEquals("House", rig.list(id))
    }

    @Test fun `sharing a list names it by its id`() = runBlocking {
        val rig = rig(task("a", "list" to str("Home")))
        rig.server.intercept = { r -> if (r.line() == "POST /api/shared-lists") json("{}") else null }
        rig.repo.sharing.shareList("Home", "to" to "Sam")
        assertEquals(listOf("""{"name":"Home","id":"list-Home","to":"Sam"}"""), rig.sent("POST /api/shared-lists").map { it.toString() })
    }

    // ---------- R2.2: only what was seen, and in order ----------

    @Test fun `emptying the trash deletes only what was on the screen, here and there`() = runBlocking {
        val rig = rig(deleted("t"), deleted("kid", "parent_id" to str("t")), task("a"))
        val seen = rig.repo.loadTrash().tasks.map { it.id }.filter { it != "kid" }
        rig.server.put(deleted("later")) // deleted in the browser while the question was on the screen
        rig.repo.deleteTask("a") // and on this phone
        assertEquals(Online.Ok(2), rig.repo.emptyTrash(seen))
        assertEquals(setOf("later", "a"), rig.server.tasks.keys)
        assertEquals("what is left is shown", setOf("later", "a"), rig.repo.trash.value.tasks.map { it.id }.toSet())
        assertNotNull("still there to put back", rig.repo.task("a"))
    }

    @Test fun `a task that was put back is not deleted with the trash that is emptied right after`() = runBlocking {
        for (points in listOf(true, false)) {
            val rig = rig(task("a"), deleted("t"), points = points)
            rig.repo.deleteTask("a")
            val seen = rig.repo.loadTrash().tasks.map { it.id }
            rig.server.intercept = { r -> if (r.line().endsWith("/restore")) json("{}", 503) else null }
            rig.repo.restoreFromTrash("a")
            assertEquals("the trash does not show it again", listOf("t"), rig.repo.loadTrash().tasks.map { it.id })
            // The server does not take the restore yet: then nothing is deleted.
            assertEquals(Online.Refused(TickRepository.CHANGE_WAITS, null), rig.repo.emptyTrash(seen))
            assertEquals(Online.Refused(TickRepository.CHANGE_WAITS, null), rig.repo.purgeTask("a"))
            assertEquals(setOf("a", "t"), rig.server.tasks.keys)
            rig.server.intercept = { null }
            assertEquals(Online.Ok(1), rig.repo.emptyTrash(seen))
            assertEquals("a is back, with points $points", setOf("a"), rig.server.tasks.keys)
            assertEquals(listOf("a"), rig.open().map { it.id })
        }
    }

    @Test fun `emptying waits for a restore that is on its way`() = runBlocking {
        val rig = rig(task("a"), deleted("t"), io = true)
        rig.repo.deleteTask("a")
        rig.repo.refresh()
        val seen = rig.repo.loadTrash().tasks.map { it.id }
        val gate = Gate(rig) { it.line().endsWith("/restore") }
        rig.repo.restoreFromTrash("a")
        gate.await()
        val empty = async(Dispatchers.IO) { rig.repo.emptyTrash(seen) }
        Thread.sleep(200)
        assertEquals("not before it", emptyList<JsonObject>(), rig.sent("POST /api/trash/empty"))
        gate.open()
        assertEquals(Online.Ok(1), empty.await())
        assertEquals(setOf("a"), rig.server.tasks.keys)
    }

    @Test fun `clearing takes what was seen, not what was ticked since, and follows a new name`() = runBlocking {
        val rig = rig(done("d1"), done("kid", more = arrayOf("parent_id" to str("d1"))), done("d2"), done("w", "Work"))
        rig.server.rename("Home", "House")
        assertEquals(Online.Ok(1), rig.repo.clearDone("Home", listOf("d1")))
        assertEquals(setOf("d2", "w"), rig.done().map { it.id }.toSet())
        assertEquals(listOf("""{"name":"Home","id":"list-Home","ids":["d1"]}"""), rig.sent("POST /api/lists/clear-done").map { it.toString() })
    }

    @Test fun `a task that was opened again here is not cleared`() = runBlocking {
        val rig = rig(done("d1"), done("d2"))
        rig.offline { repo.undoDone("d1") }
        assertEquals(Online.Ok(1), rig.repo.clearDone("Home", listOf("d1", "d2")))
        assertEquals(listOf("d1"), rig.open().map { it.id })
        rig.offline {
            repo.setDone("d1")
            assertEquals("without a connection nothing happens", Online.Offline, repo.clearDone("Home", listOf("d1")))
        }
    }

    @Test fun `more than a thousand go in several requests, and what went is gone when one fails`() = runBlocking {
        val many = (1..2300).map { done("d$it") }
        val rig = rig(*many.toTypedArray(), done("kid", more = arrayOf("parent_id" to str("d1"))))
        val seen = (rig.repo.completedIn("Home") as DoneSearch.Page).tasks.map(Task::id)
        assertEquals("all of them, not the hundred on the phone, and no subtasks", many.map { it.text("id") }.toSet(), seen.toSet())
        rig.transport.clear()
        var n = 0
        rig.server.intercept = { r -> if (r.line() == "POST /api/lists/clear-done" && ++n == 2) json("{}", 503) else null }
        assertTrue(rig.repo.clearDone("Home", seen) is Online.Refused)
        assertEquals(1300, rig.server.tasks.values.count { it.text("deleted_at") == null && it.text("parent_id") == null })
        rig.server.intercept = { null }
        assertEquals(Online.Ok(1300), rig.repo.clearDone("Home", seen.drop(1000)))
        assertEquals(listOf(1000, 1000, 1000, 300), rig.sent("POST /api/lists/clear-done").map { it.ids()!!.size })
        assertEquals(emptyList<Task>(), rig.done())
    }
}
