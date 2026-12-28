package nl.detussenpartij.tick

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/**
 * What the widget and Quick add get from the data layer through the adapter ([LegacyTasks]): the
 * state for the status line, the lists, a new task, the refresh button and plain requests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyWidgetTasksTest {
    private fun rig(vararg ids: String): LegacyRig = LegacyRig().also { rig ->
        rig.server.put(*ids.map { serverTask(it) }.toTypedArray())
        runBlocking { rig.repo.refresh() }
    }

    private fun ids(json: String): List<String> = JSONArray(json).let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).getString("id") } }

    // ---------- the state for the status line ----------

    @Test fun `the widget gets the open tasks, who is logged in and when the phone last had the server's list`() {
        val rig = rig("a", "b")
        val w = rig.tasks.widget(rig.now)
        assertEquals(listOf("a", "b"), ids(w.cache))
        assertEquals(rig.tasks.cache(), w.cache)
        assertTrue(w.paired)
        assertEquals("u1", w.userId)
        assertEquals(rig.now, w.lastSync)
        assertFalse(w.error)
        assertFalse(w.offline)
        assertEquals(0, w.waiting)
        assertNull(w.noteTitle)
    }

    @Test fun `without a login the widget is told so, with no tasks`() {
        val w = LegacyRig(account = null).tasks.widget(0)
        assertFalse(w.paired)
        assertEquals("", w.userId)
        assertEquals("[]", w.cache)
        assertEquals(0, w.lastSync)
    }

    @Test fun `a round without a connection is offline, and the changes that wait are counted at once`() {
        val rig = rig("a", "b")
        rig.server.offline = true
        rig.tasks.done("a")
        rig.tasks.done("b")
        val w = rig.tasks.widget(rig.now)
        assertTrue(w.error)
        assertTrue(w.offline)
        assertEquals(2, w.waiting)
        assertEquals("the ticked tasks are gone from the list", "[]", w.cache)

        rig.server.offline = false
        assertTrue(rig.tasks.refresh())
        val after = rig.tasks.widget(rig.now)
        assertFalse(after.error)
        assertEquals(0, after.waiting)
    }

    @Test fun `a change that is on its way is only mentioned when it waits longer than a moment`() {
        val rig = LegacyRig(dispatcher = Dispatchers.IO)
        rig.server.put(serverTask("a"))
        runBlocking { rig.repo.refresh() }
        val hold = CountDownLatch(1)
        rig.server.hold = hold
        try {
            rig.tasks.done("a")
            assertEquals("just made: the widget stays quiet", 0, rig.tasks.widget(rig.now + 1_000).waiting)
            assertEquals(0, rig.tasks.widget(rig.now + WidgetStatus.QUIET_MS).waiting)
            assertEquals("still not sent after the quiet time", 1, rig.tasks.widget(rig.now + WidgetStatus.QUIET_MS + 1).waiting)
        } finally {
            rig.server.hold = null
            hold.countDown()
        }
    }

    @Test fun `a change the server refused is the widget's note, with the task's title and the status`() {
        val rig = rig("a")
        rig.server.answers["PATCH /api/tasks/a"] = HttpResponse(403, """{"error":"Not yours","key":"err.forbidden","vars":{}}""") // no longer shared with you
        rig.now += 1_000
        rig.tasks.done("a")
        val w = rig.tasks.widget(rig.now)
        assertEquals("Task a", w.noteTitle)
        assertEquals(403, w.noteStatus)
        assertEquals(rig.now, w.noteAt)
        assertEquals("it no longer waits", 0, w.waiting)
    }

    @Test fun `a change to a task that is gone on the server lapses without a note`() {
        val rig = rig("a")
        synchronized(rig.server) { rig.server.tasks.remove("a") } // deleted elsewhere
        rig.tasks.done("a")
        val w = rig.tasks.widget(rig.now)
        assertNull(w.noteTitle)
        assertEquals(0, w.waiting)
        assertEquals("[]", w.cache)
    }

    @Test fun `what the server said about a failed round is passed on`() {
        val rig = rig("a")
        rig.server.answers["GET /api/tasks"] = HttpResponse(500, """{"error":"The database is busy","key":"err.busy","vars":{}}""")
        assertFalse(rig.tasks.refresh())
        val w = rig.tasks.widget(rig.now)
        assertTrue(w.error)
        assertFalse(w.offline)
        assertEquals(ServerError("err.busy", emptyMap(), "The database is busy"), w.reason)
        assertEquals("the phone keeps what it had", listOf("a"), ids(w.cache))
    }

    // ---------- lists ----------

    @Test fun `the lists are the server's, also empty ones, and those of the tasks on the phone`() {
        val rig = LegacyRig()
        rig.server.put(serverTask("a", more = arrayOf("list" to JsonPrimitive("Home"))))
        rig.server.lists = listOf("Home", "Work")
        assertEquals("only Inbox before the first sync", listOf("Inbox"), rig.tasks.lists())
        assertTrue(rig.tasks.refresh())
        assertEquals(listOf("Inbox", "Home", "Work"), rig.tasks.lists())
        rig.server.offline = true
        assertNotNull(rig.tasks.add("Buy stamps", "Errands", null, "{}"))
        assertTrue("a list made on this phone", "Errands" in rig.tasks.lists())
    }

    // ---------- a new task ----------

    @Test fun `a new task is in the widget's list at once, also offline, and is sent when there is a connection`() {
        val rig = rig("a")
        rig.server.offline = true
        val id = rig.tasks.add("  Buy bread ", "Groceries", "2030-01-08T07:00:00Z", """{"description":"Wholemeal"}""")
        assertNotNull(id)
        val task = JSONArray(rig.tasks.cache()).let { arr -> (0 until arr.length()).map(arr::getJSONObject).single { it.getString("id") == id } }
        assertEquals("Buy bread", task.getString("title"))
        assertEquals("Groceries", task.getString("list"))
        assertEquals("2030-01-08T07:00:00.000Z", task.getString("remind_at"))
        assertEquals("Wholemeal", task.getString("description"))
        assertTrue("a main task, so the widget shows it", task.isNull("parent_id"))
        assertEquals("on top", id, ids(rig.tasks.cache()).first())
        assertEquals(1, rig.tasks.widget(rig.now).waiting)

        rig.server.offline = false
        assertTrue(rig.tasks.sync())
        assertEquals("Buy bread", rig.server.task(id!!)!!.text("title"))
        assertEquals(0, rig.tasks.widget(rig.now).waiting)
    }

    @Test fun `the server gets the fields Quick add chose, and nothing it did not`() {
        val rig = rig()
        val more = JSONObject().put("repeat", "FREQ=WEEKLY;BYDAY=TU")
            .put("location", JSONObject().put("name", "Shop").put("lat", 52.1).put("lng", 5.1).put("radius", 150).put("trigger", "exit"))
        val id = rig.tasks.add("Bins out", null, "2030-01-08T07:00:00Z", more.toString())!!
        val sent = TickJson.parseToJsonElement(rig.server.requests.single { it.method == "POST" }.body!!) as JsonObject
        assertEquals(setOf("id", "title", "remind_at", "list", "repeat", "location", "at", "sent"), sent.keys + setOf("at", "sent"))
        assertEquals("Inbox", sent.text("list"))
        assertEquals("FREQ=WEEKLY;BYDAY=TU", sent.text("repeat"))
        assertEquals("exit", (sent["location"] as JsonObject).text("trigger"))
        // What the server made of it is what the widget shows after the round.
        val shown = JSONArray(rig.tasks.cache()).getJSONObject(0)
        assertEquals(id, shown.getString("id"))
        assertEquals("FREQ=WEEKLY;BYDAY=TU", shown.getJSONObject("repeat").getString("rule"))
        assertEquals("Shop", shown.getJSONObject("location").getString("name"))

        val plain = rig.tasks.add("Call Sam", "", null, "")!!
        val second = TickJson.parseToJsonElement(rig.server.requests.last { it.method == "POST" }.body!!) as JsonObject
        assertEquals(plain, second.text("id"))
        assertEquals(setOf("id", "title", "list"), second.keys - setOf("at", "sent"))
    }

    @Test fun `a task without a title, or without a login, is not kept`() {
        assertNull(rig().tasks.add("   ", null, null, "{}"))
        assertNull(LegacyRig(account = null).tasks.add("Buy bread", null, null, "{}"))
    }

    // ---------- the refresh button ----------

    @Test fun `refresh sends what waits and fetches the tasks and the lists, also right after a failed round`() {
        val rig = rig("a")
        rig.server.offline = true
        rig.tasks.done("a")
        assertFalse(rig.tasks.refresh())
        rig.server.offline = false
        rig.server.put(serverTask("b"))
        rig.server.requests.clear()
        assertTrue("asked by the user, so not skipped because a round just failed", rig.tasks.refresh())
        assertEquals(listOf("PATCH /api/tasks/a", "GET /api/lists", "GET /api/tasks").sorted(), rig.server.lines().sorted())
        assertEquals(listOf("b"), ids(rig.tasks.cache()))
    }

    // ---------- plain requests ----------

    @Test fun `a plain request gives the server's answer, its refusal, or that there was none`() {
        val rig = rig()
        rig.server.answers["POST /api/calendar/refresh"] = HttpResponse(200, """{"events":[]}""")
        val ok = rig.tasks.call("POST", "/api/calendar/refresh", "{}")
        assertTrue(ok.ok)
        assertEquals("""{"events":[]}""", ok.body)
        assertEquals("{}", rig.server.requests.last().body)

        rig.server.answers["POST /api/calendar/refresh"] = HttpResponse(403, """{"error":"no","key":"err.forbidden","vars":{}}""")
        val refused = rig.tasks.call("POST", "/api/calendar/refresh", "{}")
        assertFalse(refused.ok)
        assertEquals(403, refused.status)
        assertEquals("", refused.body)

        assertEquals("an endpoint this Tick does not have", 404, rig.tasks.call("GET", "/api/places", null).status)

        rig.server.offline = true
        assertEquals(LegacyTasks.Answer.OFFLINE, rig.tasks.call("GET", "/api/places", null).status)
        assertEquals(LegacyTasks.Answer.NO_ACCOUNT, LegacyRig(account = null).tasks.call("GET", "/api/places", null).status)
    }

    @Test fun `the query of a request reaches the server as it was written`() {
        val rig = rig()
        rig.server.answers["GET /api/geocode"] = HttpResponse(200, "[]")
        assertTrue(rig.tasks.call("GET", "/api/geocode?q=Dam%201%2C%20Amsterdam", null).ok)
        assertTrue(rig.server.requests.last().url.endsWith("/api/geocode?q=Dam%201%2C%20Amsterdam"))
    }

    @Test fun `whether this Tick offers calendars is known after the first answer of the server`() {
        val without = rig()
        assertFalse(without.tasks.serverFlag("calendarFeeds"))
        val with = LegacyRig()
        with.server.calendars = true
        assertFalse("not asked yet", with.tasks.serverFlag("calendarFeeds"))
        runBlocking { with.repo.refresh() }
        assertTrue(with.tasks.serverFlag("calendarFeeds"))
        assertFalse(with.tasks.serverFlag("somethingElse"))
    }
}
