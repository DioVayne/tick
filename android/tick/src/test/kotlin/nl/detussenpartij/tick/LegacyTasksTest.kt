package nl.detussenpartij.tick

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/** The adapter the copied location classes get their tasks from, and write to the server through. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyTasksTest {
    private fun rig(vararg ids: String): LegacyRig = LegacyRig().also { rig ->
        rig.server.put(*ids.map { serverTask(it, lat = 52.0) }.toTypedArray())
        runBlocking { rig.repo.refresh() }
    }

    @Test fun `the cache is the open tasks as the server gave them, as one JSON array`() {
        val rig = LegacyRig()
        rig.server.put(
            serverTask("a", lat = 52.370216, lng = 4.895168, radius = 150, trigger = "exit", place = "Home"),
            serverTask("b"),
            serverTask("c", lat = 51.5, more = arrayOf("done" to JsonPrimitive(true))),
        )
        assertEquals("nothing fetched yet", "[]", rig.tasks.cache())
        runBlocking { rig.repo.refresh() }

        val arr = JSONArray(rig.tasks.cache())
        assertEquals(2, arr.length())
        val a = arr.getJSONObject(0)
        assertEquals("a", a.getString("id"))
        assertEquals("Task a", a.getString("title"))
        assertFalse(a.getBoolean("location_notified"))
        val loc = a.getJSONObject("location")
        assertEquals(52.370216, loc.getDouble("lat"), 0.0)
        assertEquals(4.895168, loc.getDouble("lng"), 0.0)
        assertEquals(150, loc.getInt("radius"))
        assertEquals("exit", loc.getString("trigger"))
        assertEquals("Home", loc.getString("name"))
        assertTrue("a task without a place has location null", arr.getJSONObject(1).isNull("location"))
        // What GeoPlan makes of it is what it made of the old cache.
        assertEquals(GeoPlan.key(loc), GeoPlan.select(arr, org.json.JSONObject(), GeoPlan.MAX)[0].key)
    }

    @Test fun `a task ticked on this phone is gone from the cache at once, also offline`() {
        val rig = rig("a", "b")
        rig.server.offline = true
        rig.tasks.done("a")
        assertEquals(listOf("b"), ids(rig.tasks.cache()))
        assertEquals("the old list of ticks that wait is always empty", 0, rig.tasks.pending().length())
        rig.tasks.undo("a")
        assertEquals(listOf("a", "b"), ids(rig.tasks.cache()).sorted())
    }

    @Test fun `ticking goes to the server through the outbox`() {
        val rig = rig("a")
        rig.tasks.done("a")
        assertEquals(true, rig.server.task("a")!!.flagOf("done"))
        assertTrue(rig.server.writes().toString(), rig.server.writes().single().startsWith("PATCH /api/tasks/a "))
    }

    @Test fun `a change that is still on its way when a receiver is done, is left to the flush job`() {
        val rig = LegacyRig(dispatcher = kotlinx.coroutines.Dispatchers.IO)
        rig.server.put(serverTask("a", lat = 52.0), serverTask("b", lat = 52.0))
        runBlocking { rig.repo.refresh() }
        val slow = java.util.concurrent.CountDownLatch(1)
        rig.server.hold = slow
        rig.tasks.done("a")
        assertEquals(1, rig.flushes)
        rig.tasks.locationNotified("b", true)
        assertEquals(2, rig.flushes)
        rig.server.hold = null
        slow.countDown()

        // Sent before the receiver is done: no job.
        val quick = rig("a")
        quick.tasks.done("a")
        assertEquals(0, quick.flushes)
    }

    @Test fun `location_notified is set on the phone at once and sent to the server`() {
        val rig = rig("a")
        assertTrue(rig.tasks.locationNotified("a", true))
        assertTrue(JSONArray(rig.tasks.cache()).getJSONObject(0).getBoolean("location_notified"))
        assertEquals(true, rig.server.task("a")!!.flagOf("location_notified"))
        // The outbox adds when the change was made and sent; the server needs nothing else.
        assertTrue(rig.server.writes().toString(), rig.server.writes().single().startsWith("""PATCH /api/tasks/a {"location_notified":true,"at":"""))

        assertTrue(rig.tasks.locationNotified("a", false))
        assertEquals(false, rig.server.task("a")!!.flagOf("location_notified"))
    }

    @Test fun `offline the change waits and is sent with the next sync`() {
        val rig = rig("a")
        rig.server.offline = true
        assertTrue("kept on the phone", rig.tasks.locationNotified("a", true))
        assertTrue(JSONArray(rig.tasks.cache()).getJSONObject(0).getBoolean("location_notified"))
        assertEquals(false, rig.server.task("a")!!.flagOf("location_notified"))

        rig.server.offline = false
        assertTrue(rig.tasks.sync())
        assertEquals(true, rig.server.task("a")!!.flagOf("location_notified"))
        assertTrue("and the fetched list does not undo it", JSONArray(rig.tasks.cache()).getJSONObject(0).getBoolean("location_notified"))
    }

    @Test fun `a change of a task that is gone, or without a login, is not kept`() {
        val rig = rig("a")
        assertFalse(rig.tasks.locationNotified("nope", true))
        val nobody = LegacyRig(account = null)
        assertFalse(nobody.tasks.locationNotified("a", true))
        assertFalse(nobody.tasks.sync())
        assertEquals("[]", nobody.tasks.cache())
    }

    @Test fun `fresh asks the server first`() {
        val rig = rig("a")
        rig.server.put(serverTask("b", lat = 51.0))
        rig.server.requests.clear()
        assertEquals(listOf("a", "b"), ids(rig.tasks.fresh(5_000)))
        assertEquals(listOf("GET /api/tasks"), rig.server.lines())
    }

    @Test fun `fresh without a connection gives what the phone had`() {
        val rig = rig("a")
        rig.server.put(serverTask("b", lat = 51.0))
        rig.server.offline = true
        assertEquals(listOf("a"), ids(rig.tasks.fresh(5_000)))
    }

    @Test fun `fresh does not wait longer than asked for a slow server`() {
        val rig = LegacyRig(dispatcher = Dispatchers.IO)
        rig.server.put(serverTask("a", lat = 52.0))
        runBlocking { rig.repo.refresh() }
        rig.server.put(serverTask("b", lat = 51.0))
        val hold = CountDownLatch(1)
        rig.server.hold = hold
        try {
            val started = System.nanoTime()
            assertEquals(listOf("a"), ids(rig.tasks.fresh(200)))
            val took = (System.nanoTime() - started) / 1_000_000
            assertTrue("took $took ms", took < 4_000)
        } finally {
            rig.server.hold = null
            hold.countDown()
        }
        // The round goes on by itself: a moment later the phone has the new task.
        val until = System.currentTimeMillis() + 5_000
        while (ids(rig.tasks.cache()).size < 2 && System.currentTimeMillis() < until) Thread.sleep(20)
        assertEquals(listOf("a", "b"), ids(rig.tasks.cache()))
    }

    @Test fun `post reports to the server as the account, and says whether it arrived`() {
        val rig = rig("a")
        rig.server.requests.clear()
        assertTrue(rig.tasks.post("/api/device", """{"name":"Phone","notifications":true}"""))
        val sent = rig.server.requests.single()
        assertEquals("POST", sent.method)
        assertEquals("https://tick.test/api/device", sent.url)
        assertEquals("Bearer tick_test", sent.headers["Authorization"])
        assertEquals("""{"name":"Phone","notifications":true}""", sent.body)

        rig.server.offline = true
        assertFalse(rig.tasks.post("/api/device", "{}"))
        assertFalse("nobody logged in", LegacyRig(account = null).tasks.post("/api/device", "{}"))
        assertFalse("not JSON", rig.tasks.post("/api/device", "{"))
    }

    @Test fun `the override is what every class gets`() {
        val rig = rig("a")
        assertNull(LegacyTasks.override)
        LegacyTasks.override = rig.tasks
        try {
            assertTrue(LegacyTasks.of(org.robolectric.RuntimeEnvironment.getApplication()) === rig.tasks)
        } finally {
            LegacyTasks.override = null
        }
    }

    private fun ids(json: String): List<String> = JSONArray(json).let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).getString("id") } }
}
