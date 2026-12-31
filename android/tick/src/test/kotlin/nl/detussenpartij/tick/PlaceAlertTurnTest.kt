package nl.detussenpartij.tick

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.sync.LogicRepeatEngine
import nl.detussenpartij.tick.core.sync.SyncHooks
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A place alert belongs to one time: after it was swiped away or completed the 15-minute check does not give the same
 * arrival again, and "Complete" on an alert that is still on the screen never ticks the next time of a repeating task.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PlaceAlertTurnTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rig = LegacyRig()
    private val geofences = FakeGeofences()
    private val nm get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Before fun setUp() {
        rig.engine.repeatEngine = LogicRepeatEngine
        rig.engine.onRound = { round -> SyncHooks.runAfterSync(app, round) }
        LegacyFakes.install(app, rig, geofences, FakeActivities())
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().putString("token", "tick_test").commit()
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION, Manifest.permission.POST_NOTIFICATIONS,
        )
    }

    @After fun tearDown() = LegacyFakes.reset()

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    private fun sync() = offMain { runBlocking { rig.repo.refresh() } }

    private fun at(minutes: Long) = IsoTime.format(rig.now + minutes * 60_000L)

    private fun daily(id: String) = serverTask(id, lat = 52.0, more = arrayOf(
        "remind_at" to JsonPrimitive(at(-60)),
        "repeat" to buildJsonObject {
            put("rule", "FREQ=DAILY")
            put("start", at(-60))
            put("at", at(-60))
        },
    ))

    private fun open(id: String): JSONObject? = JSONArray(rig.tasks.cache()).let { a -> (0 until a.length()).map(a::getJSONObject).firstOrNull { it.getString("id") == id } }
    private fun turn(id: String): String = open(id)!!.getJSONObject("repeat").getString("at")
    private fun fences() = GeoPlan.select(JSONArray(rig.tasks.cache()), Prefs.locFired(app), GeoPlan.MAX)

    /** What the 15-minute check says when the phone stands at the place. */
    private fun arrivals(): List<String> = NetPlan.check(fences(), Prefs.netOutside(app), 52.0, 4.9, 20.0).arrived

    /** You were outside at the last check; then Android reports the arrival and the alert shows. */
    private fun arrive(id: String): String {
        val fence = fences().first { it.id == id }
        Prefs.setNetOutside(app, JSONObject().put(id, fence.key).put("other", "k"))
        assertEquals(1, GeofenceReceiver.handle(app, listOf(GeoPlan.requestId(fence)), false, null, false))
        settle()
        return fence.key
    }

    /**
     * Taps "Complete" on this alert. Robolectric only delivers to receivers with a filter in the manifest, so the
     * receiver is registered here and gets the same intent without the class name.
     */
    private fun complete(alert: Notification) {
        PrefsUserSwitches(app).set("widget", false) // with a widget the receiver stays busy as long as Undo shows
        val receiver = ActionReceiver()
        app.registerReceiver(receiver, IntentFilter(ActionReceiver.ACTION_DONE).apply { addDataScheme("tick") }, Context.RECEIVER_NOT_EXPORTED)
        app.sendBroadcast(Intent(shadowOf(alert.actions.single().actionIntent).savedIntent).setComponent(null))
        settle()
        Thread.sleep(700) // the receiver works on a thread of its own
        settle()
        app.unregisterReceiver(receiver)
    }

    private fun alert(id: String): Notification? = nm.getNotification(id, 1)

    @Test fun `an alert that was swiped away does not come back while you are still there`() {
        rig.server.put(serverTask("a", lat = 52.0))
        sync()
        val key = arrive("a")
        ActionReceiver.dismissed(app, "a", key)
        settle()
        assertEquals("watched again for next time", 1, fences().size)
        assertEquals(emptyList<String>(), arrivals())
        assertEquals("another task keeps what was known of it", "k", Prefs.netOutside(app).optString("other"))
    }

    @Test fun `completing a repeating task does not ring for its next time while you are still there`() {
        rig.server.put(daily("a"))
        sync()
        arrive("a")
        rig.server.offline = true
        complete(alert("a")!!)
        assertEquals(at(23 * 60), turn("a"))
        Prefs.setLocFired(app, JSONObject()) // what the next sync does
        assertEquals("watched again for next time", 1, fences().size)
        assertEquals(emptyList<String>(), arrivals())
    }

    @Test fun `Complete on an alert of a time that has passed does nothing`() {
        rig.server.put(daily("a"))
        sync()
        arrive("a")
        rig.server.offline = true
        // Ticked in the app: the task is on tomorrow; the alert is still on the screen.
        val alert = alert("a")!!
        runBlocking { rig.repo.setDone("a") }
        assertEquals(at(23 * 60), turn("a"))
        complete(alert)
        assertEquals("tomorrow is still to do", at(23 * 60), turn("a"))
        assertNull(alert("a"))
    }

    @Test fun `an alert goes when its task was done, deleted, moved on or lost its place elsewhere`() {
        rig.server.put(daily("rolled"), serverTask("done", lat = 52.0), serverTask("gone", lat = 52.0), serverTask("unplaced", lat = 52.0), serverTask("stays", lat = 52.0))
        sync()
        for (id in listOf("rolled", "done", "gone", "unplaced", "stays")) arrive(id)
        assertEquals(5, app.getSystemService(NotificationManager::class.java).shown().size)

        val t = rig.server.tasks
        t["rolled"] = JsonObject(daily("rolled") + ("repeat" to buildJsonObject {
            put("rule", "FREQ=DAILY")
            put("start", at(-60))
            put("at", at(23 * 60))
        }))
        t["done"] = JsonObject(t.getValue("done") + ("done" to JsonPrimitive(true)))
        t.remove("gone")
        t["unplaced"] = serverTask("unplaced")
        rig.now += 60_000
        sync()
        assertEquals(1, app.getSystemService(NotificationManager::class.java).shown().size)
        assertNotNull(alert("stays"))
    }
}
