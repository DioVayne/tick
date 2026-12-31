package nl.detussenpartij.tick

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.PrefsAccountStore
import nl.detussenpartij.tick.core.model.IsoTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What must stay exactly as the old app had it, because Android or the phone remembers it across the switch-over
 * ([LegacyInvariants]): the names and numbers the system keeps, and where the phone keeps its own state. A test that
 * fails here means an installed app would lose its geofences, its alarm, a notification's buttons or its state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyInvariantsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(LegacyInvariants.PREFS, Context.MODE_PRIVATE)
    private val geofences = FakeGeofences()
    private val activities = FakeActivities()
    private lateinit var rig: LegacyRig

    @Before fun setUp() {
        rig = LegacyRig()
        LegacyFakes.install(app, rig, geofences, activities)
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACTIVITY_RECOGNITION,
        )
    }

    @After fun tearDown() = LegacyFakes.reset()

    private fun exists(code: Int, receiver: Class<*>, flags: Int): Boolean =
        PendingIntent.getBroadcast(app, code, Intent(app, receiver), PendingIntent.FLAG_NO_CREATE or flags) != null

    @Test fun `the receivers keep their class names`() {
        assertEquals("nl.detussenpartij.tick.GeofenceReceiver", GeofenceReceiver::class.java.name)
        assertEquals("nl.detussenpartij.tick.ActionReceiver", ActionReceiver::class.java.name)
        assertEquals("nl.detussenpartij.tick.ActivityReceiver", ActivityReceiver::class.java.name)
        assertEquals("nl.detussenpartij.tick.CondAllAlarm", CondAllAlarm::class.java.name)
        assertEquals("nl.detussenpartij.tick.PlaceCheck\$Receiver", PlaceCheck.Receiver::class.java.name)
        assertEquals("nl.detussenpartij.tick.BootReceiver", BootReceiver::class.java.name)
    }

    @Test fun `the PendingIntents keep their request codes`() {
        assertEquals(listOf(4, 5, 7, 0x71C4), listOf(LegacyInvariants.GEOFENCES, LegacyInvariants.ACTIVITY, LegacyInvariants.CONDALL, LegacyInvariants.PLACECHECK))
        val soon = IsoTime.format(System.currentTimeMillis() + 60 * 60_000L)
        val waiting = JSONArray().put(JSONObject(serverTask("a", lat = 52.0, more = arrayOf("remind_at" to JsonPrimitive(soon), "conditions" to JsonPrimitive("all"))).toString()))

        assertFalse(exists(4, GeofenceReceiver::class.java, PendingIntent.FLAG_MUTABLE))
        Geo.apply(app, waiting, true)
        assertTrue("geofences", exists(4, GeofenceReceiver::class.java, PendingIntent.FLAG_MUTABLE))
        assertTrue("the alarm of condall", exists(7, CondAllAlarm::class.java, PendingIntent.FLAG_IMMUTABLE))
        assertEquals(1, shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.size)

        // Only for somebody who is logged in.
        PrefsAccountStore(app).save(Account("https://tick.test", "tick_test", "u1"))
        Prefs.setRoadOn(app, true)
        Road.subscribe(app)
        // The Google Play build has no "on the road" and so never asks Android for it.
        assertEquals("driving and cycling", !BuildConfig.PLAY_STORE, exists(5, ActivityReceiver::class.java, PendingIntent.FLAG_MUTABLE))

        PlaceCheck.schedule(app)
        assertTrue("the test notification", exists(0x71C4, PlaceCheck.Receiver::class.java, PendingIntent.FLAG_IMMUTABLE))
        val check = app.getSharedPreferences("tick_placecheck", Context.MODE_PRIVATE)
        assertTrue(check.contains("requested") && check.contains("fired"))
    }

    @Test fun `a place notification keeps its channel, buttons and extras`() {
        assertEquals("locatie", Notify.CHANNEL)
        assertEquals(BuildConfig.APPLICATION_ID + ".DONE", ActionReceiver.ACTION_DONE)
        assertEquals(BuildConfig.APPLICATION_ID + ".UNDO", ActionReceiver.ACTION_UNDO)
        assertEquals(BuildConfig.APPLICATION_ID + ".DISMISSED", ActionReceiver.ACTION_DISMISSED)
        assertEquals(listOf("id", "key", "fromNotification", "tickedAt"), listOf(ActionReceiver.EXTRA_ID, ActionReceiver.EXTRA_KEY, ActionReceiver.EXTRA_FROM_NOTIFICATION, ActionReceiver.EXTRA_TICKED_AT))

        assertTrue(Notify.location(app, "task-1", "52.0|4.9|200.0|enter", "2030-01-07T09:00:00.000Z", "Buy bread", "📍 Arrived at Shop"))
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        val shown = nm.getNotification("task-1", 1)
        assertNotNull("under the id of its task, as every notification of a task (TaskNotes)", shown)
        assertEquals("locatie", shown.channelId)
        assertEquals("52.0|4.9|200.0|enter", shown.extras.getString("tick_key"))

        val open = shadowOf(shown.contentIntent).savedIntent
        assertEquals("tick://taak/task-1", open.dataString)
        assertEquals("task-1", open.getStringExtra("id"))
        assertEquals("it opens this app by name, not through a link another app could claim", app.packageName, open.`package` ?: open.component?.packageName)

        val done = shadowOf(shown.actions.single().actionIntent)
        assertEquals(ActionReceiver.ACTION_DONE, done.savedIntent.action)
        assertEquals("task-1", done.savedIntent.getStringExtra("id"))
        assertTrue(done.savedIntent.getBooleanExtra("fromNotification", false))
        assertEquals("the time it was shown for", "2030-01-07T09:00:00.000Z", done.savedIntent.getStringExtra("occurrence"))
        assertEquals(ActionReceiver::class.java.name, done.savedIntent.component!!.className)

        val swiped = shadowOf(shown.deleteIntent)
        assertEquals(ActionReceiver.ACTION_DISMISSED, swiped.savedIntent.action)
        assertEquals("52.0|4.9|200.0|enter", swiped.savedIntent.getStringExtra("key"))
        assertEquals("task-1".hashCode() xor 0x5EED, swiped.requestCode)

        Notify.cancel(app, "task-1", null)
        assertNull(nm.getNotification("task-1", 1))
    }

    @Test fun `a geofence keeps the shape of its request id`() {
        val task = JSONObject(serverTask("task-1", lat = 52.0, lng = 4.9, radius = 200).toString())
        val fence = GeoPlan.select(JSONArray().put(task), JSONObject(), GeoPlan.MAX).single()
        assertEquals("52.0|4.9|200.0|enter", GeoPlan.key(task.getJSONObject("location")))
        assertEquals("task-1#52.0|4.9|200.0|enter", GeoPlan.requestId(fence))
        // What a geofence of the old app carries can be read back.
        val road = "task-1#52.0|4.9|200.0|enter@car:750.0"
        assertEquals("task-1", GeoPlan.taskId(road))
        assertEquals("52.0|4.9|200.0|enter", GeoPlan.fenceKey(road))
        assertEquals("car", GeoPlan.roadMode(road))
        assertEquals(750f, GeoPlan.roadRadius(road), 0f)
        assertEquals(2, GeoPlan.placeIndex("task-1#mabc/2"))
    }

    @Test fun `the phone keeps its state in the same file under the same names`() {
        assertEquals("tick", LegacyInvariants.PREFS)
        Prefs.markLocFired(app, mapOf("a" to "k"))
        Prefs.markLocSynced(app, "a")
        Prefs.markLocRearm(app, "a", "k")
        Prefs.setCondInitial(app, JSONObject().put("a", "m"))
        Prefs.setGeo(app, "sig", listOf("a#k"))
        Prefs.setGeoFullAt(app, 5)
        Prefs.log(app, GeoLog.netNoFix(1))
        Prefs.setNetOutside(app, JSONObject().put("a", "k"))
        Prefs.setRoad(app, "car", 1, "{}")
        Prefs.setDeviceStatus(app, "{}", 1)
        Prefs.addArrival(app, JSONObject().put("at", 1))
        Prefs.setRoadOn(app, true)
        prefs.edit().putString("token", "tick_x").putString("base", "https://tick.test").putString("userId", "u1").commit()
        shadowOf(Looper.getMainLooper()).idle()

        val account = setOf("token", "base", "userId")
        assertEquals((LegacyInvariants.WIPED + LegacyInvariants.KEPT).toSet() + account, prefs.all.keys)

        Prefs.wipeAccountData(app, false)
        assertEquals("what belongs to the phone stays, and the login is not this code's to remove", LegacyInvariants.KEPT.toSet() + account, prefs.all.keys)
        assertEquals("""[{"at":1}]""", Prefs.arrivals(app))
        assertTrue(Prefs.roadOn(app))
        assertEquals("tick_x", Prefs.token(app))
    }

    @Test fun `whether place alerts are on is the user's own switch, on unless switched off`() {
        assertEquals("places", Features.PLACES)
        assertTrue(Features.on(app, Features.PLACES))
        app.getSharedPreferences("tick_features_user", Context.MODE_PRIVATE).edit().putBoolean("places", false).commit()
        assertFalse(Features.on(app, Features.PLACES))
        assertFalse(Geo.active(app))
        assertEquals("off", DeviceStatus.location(app))
    }

    /** After a return the app before this one takes away what it knows of when somebody else logs in there; the rest is for the takeover. */
    @Test fun `what only this app keeps of an account is exactly what the old app does not know`() {
        val old = java.io.File("../app/src/main/java/nl/detussenpartij/tick/Prefs.java").readText()
        val ours = (LegacyInvariants.WIPED + LegacyInvariants.WIDGET_WIPED + LegacyInvariants.PHONE_WIPED + LegacyInvariants.OLD_WIPED).toSet() - "nextLeft"
        assertEquals(LegacyInvariants.OWN_WIPED.toSet(), ours.filterNot { "\"$it\"" in old }.toSet())
        prefs.edit().apply { for (key in ours + "quickDraft") putString(key, "x") }.commit()
        Prefs.wipeOwnData(app)
        assertEquals("what is the next person's already", ours + "quickDraft" - LegacyInvariants.OWN_WIPED.toSet(), prefs.all.keys)
    }
}
