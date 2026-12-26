package nl.detussenpartij.tick

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import java.lang.reflect.Proxy
import android.os.SystemClock
import android.location.Location
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.location.FusedLocationProviderClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.PrefsAccountStore
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncRound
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
 * The location classes copied from the old app on the data layer of the new one: what follows a sync, what a geofence
 * and a swiped notification do, what happens after a restart, when the account goes and when place alerts are switched
 * off. Android's side (geofences, driving and cycling) is a fake that notes what was asked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyLocationTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var rig: LegacyRig
    private val geofences = FakeGeofences()
    private val activities = FakeActivities()
    private val prefs get() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)

    @Before fun setUp() {
        rig = LegacyRig()
        // What follows a round, as TickCore wires it in the app.
        rig.engine.onRound = { round -> SyncHooks.runAfterSync(app, round) }
        LegacyFakes.install(app, rig, geofences, activities)
        prefs.edit().putString("token", "tick_test").commit()
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACTIVITY_RECOGNITION,
        )
    }

    @After fun tearDown() {
        LegacyFakes.reset()
    }

    /** What asking for driving and cycling leads to: nothing in the Google Play build, which has no "on the road". */
    private val subscribe = if (BuildConfig.PLAY_STORE) emptyList() else listOf("subscribe")

    /** Lets Android's answers (which arrive on the main thread) come in. */
    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    private fun sync() = offMain { runBlocking { rig.repo.refresh() } }

    /** As [BootReceiver] does it: on a thread of its own. */
    private fun restart(refresh: Boolean) = offMain { BootReceiver.restart(app, refresh) }

    private fun place(id: String, lat: Double = 52.0, trigger: String = "enter") = serverTask(id, lat = lat, trigger = trigger)

    private fun key(id: String): String = GeoPlan.key(JSONObject(rig.server.task(id).toString()).getJSONObject("location"))

    private fun rid(id: String): String = GeoPlan.select(JSONArray(rig.tasks.cache()), JSONObject(), GeoPlan.MAX).first { it.id == id }.let(GeoPlan::requestId)

    private fun log(): List<JSONObject> = JSONArray(Prefs.geoLog(app)).let { arr -> (0 until arr.length()).map(arr::getJSONObject) }

    private fun switchPlaces(on: Boolean) = PrefsUserSwitches(app).set("places", on)

    // ---------- after a sync ----------

    @Test fun `after a sync the places are registered with Android, and only again when they change`() {
        rig.server.put(place("a"), place("b", lat = 51.0, trigger = "exit"), serverTask("c"))
        sync()
        // The first time Android cannot have them yet (no PendingIntent): everything, and the log says why.
        assertEquals(listOf("remove all", "add ${rid("a")},${rid("b")}"), geofences.calls)
        assertEquals("${rig.server.task("a")!!["id"]}".trim('"') + "#" + key("a"), rid("a"))
        val reg = log().last { it.getString("kind") == GeoLog.REG }
        assertEquals(GeoLog.Why.LOST, reg.getString("why"))
        assertEquals(2, reg.getInt("n"))
        assertTrue(Prefs.geoSig(app).isNotEmpty())
        assertEquals(setOf(rid("a"), rid("b")), Prefs.geoIds(app))

        geofences.calls.clear()
        sync()
        assertEquals("nothing changed", emptyList<String>(), geofences.calls)

        // A new place: only the difference, the others stay as they are.
        rig.server.put(place("d", lat = 50.0))
        sync()
        assertEquals(listOf("add ${rid("d")}"), geofences.calls)
    }

    @Test fun `a sync that did not reach the server leaves the places alone`() {
        rig.server.put(place("a"))
        rig.server.offline = true
        sync()
        assertEquals(emptyList<String>(), geofences.calls)
        assertEquals("", Prefs.geoSig(app))

        // Nor does it take away what was registered before.
        rig.server.offline = false
        sync()
        val before = Prefs.geoSig(app)
        geofences.calls.clear()
        rig.server.offline = true
        sync()
        assertEquals(emptyList<String>(), geofences.calls)
        assertEquals(setOf(rid("a")), geofences.registered)
        assertEquals(before, Prefs.geoSig(app))
    }

    @Test fun `what a test left running is over before the next one gets its fakes`() {
        rig.server.put(place("a"))
        sync()
        val go = CompletableDeferred<Unit>()
        var begun = false
        var after = false
        rig.engine.onRound = {
            begun = true
            go.await()
            after = true
        }
        // A tick syncs by itself; what follows that round is not waited for.
        rig.tasks.done("a")
        val work = rig.scope.coroutineContext.job
        waitFor { begun }
        LegacyFakes.reset()
        assertTrue(work.isCompleted)
        go.complete(Unit)
        assertFalse(after)
    }

    @Test fun `once a day everything is registered again`() {
        rig.server.put(place("a"))
        sync()
        geofences.calls.clear()
        Prefs.setGeoFullAt(app, System.currentTimeMillis() - 25 * 60 * 60_000L)
        sync()
        assertEquals(listOf("remove all", "add ${rid("a")}"), geofences.calls)
        assertEquals(GeoLog.Why.DAILY, log().last { it.getString("kind") == GeoLog.REG }.getString("why"))
    }

    @Test fun `the state of this phone is reported after a sync, once`() {
        rig.server.put(place("a"))
        sync()
        val sent = rig.server.requests.single { it.method == "POST" && it.url.endsWith("/api/device") }
        val status = JSONObject(sent.body!!)
        assertEquals("always", status.getString("location"))
        assertTrue(status.getBoolean("notifications"))
        sync()
        assertEquals(1, rig.server.requests.count { it.url.endsWith("/api/device") })
    }

    @Test fun `without the permission nothing is registered and the signature is wiped`() {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        Prefs.setGeo(app, "old", listOf("x#1"))
        rig.server.put(place("a"))
        sync()
        assertEquals(listOf("remove all"), geofences.calls)
        assertEquals("", Prefs.geoSig(app))
        assertNull(Prefs.geoIds(app))
        assertEquals("foreground", JSONObject(rig.server.requests.single { it.url.endsWith("/api/device") }.body!!).getString("location"))
    }

    // ---------- a geofence fires ----------

    @Test fun `a geofence shows the notification once and tells the server through the outbox`() {
        rig.server.put(place("a"))
        sync()
        geofences.calls.clear()
        rig.server.requests.clear()
        val rid = rid("a")
        val key = key("a")

        assertEquals(1, GeofenceReceiver.handle(app, listOf(rid), false, null, false))
        settle()
        val nm = app.getSystemService(NotificationManager::class.java)
        val shown = shadowOf(nm).allNotifications.single()
        assertEquals("Task a", shadowOf(shown).contentTitle.toString())
        assertEquals("📍 Arrived at Work", shadowOf(shown).contentText.toString())
        assertEquals(Notify.CHANNEL, shown.channelId)
        assertNotNull(shadowOf(nm).getNotification("a".hashCode()))
        // It asked the server first whether the task is still open, then said the alert went off.
        assertEquals("GET /api/tasks", rig.server.lines().first())
        assertEquals(true, rig.server.task("a")!!.flagOf("location_notified"))
        assertTrue(geofences.calls.toString(), "remove $rid" in geofences.calls)
        assertEquals(GeoLog.SHOWN, log().last { it.getString("kind") == GeoLog.DECIDE }.getString("result"))

        // Android reports the same place again: no second notification.
        assertEquals(0, GeofenceReceiver.handle(app, listOf(rid), false, null, false))
        assertEquals(1, shadowOf(nm).allNotifications.size)
        // What the phone remembered about it is tidied once the server knows.
        assertFalse(Prefs.locFired(app).has("a"))
        assertEquals(key, key("a"))
    }

    @Test fun `offline the notification still comes and the server hears it later`() {
        rig.server.put(place("a"))
        sync()
        rig.server.offline = true
        assertEquals(1, GeofenceReceiver.handle(app, listOf(rid0("a")), false, null, false))
        settle()
        assertEquals(key("a"), Prefs.locFired(app).getString("a"))
        assertTrue("handed to the outbox", Prefs.locSynced(app).has("a"))
        assertEquals(false, rig.server.task("a")!!.flagOf("location_notified"))
        // Not a second time while the server does not know yet.
        assertEquals(0, GeofenceReceiver.handle(app, listOf(rid0("a")), false, null, false))

        rig.server.offline = false
        rig.now += 10 * 60_000L
        sync()
        assertEquals(true, rig.server.task("a")!!.flagOf("location_notified"))
        assertFalse(Prefs.locFired(app).has("a"))
    }

    /** The request id of a task's place whatever the phone already noted about it. */
    private fun rid0(id: String): String = id + "#" + key(id)

    @Test fun `a task that was done elsewhere gives no notification`() {
        rig.server.put(place("a"))
        sync()
        val rid = rid("a")
        rig.server.put(serverTask("a", lat = 52.0, more = arrayOf("done" to JsonPrimitive(true))))
        assertEquals(0, GeofenceReceiver.handle(app, listOf(rid), false, null, false))
        assertEquals(0, shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.size)
        assertEquals("GEEN_TAAK", log().last { it.getString("kind") == GeoLog.DECIDE }.getString("result"))
    }

    @Test fun `a notification that was shown but never handed on is told after the next sync`() {
        rig.server.put(place("a"), place("gone", lat = 50.0))
        sync()
        Prefs.markLocFired(app, mapOf("a" to key("a"), "gone" to key("gone"), "never" to "1|2|3|enter"))
        rig.server.tasks.remove("gone")
        rig.server.requests.clear()
        sync()
        assertTrue(rig.server.writes().toString(), rig.server.writes().any { it.startsWith("""PATCH /api/tasks/a {"location_notified":true""") })
        assertEquals(true, rig.server.task("a")!!.flagOf("location_notified"))
        // A task that is gone needs no memory; the one that was just handed on is tidied by the round that sent it,
        // which goes by itself.
        waitFor { Prefs.locFired(app).length() == 0 }
    }

    @Test fun `a place that was set again on the server may go off again`() {
        rig.server.put(place("a"))
        sync()
        // Shown and handed on a while ago, and the server now says it is not notified: someone set the place again.
        Prefs.markLocFired(app, mapOf("a" to key("a")))
        prefs.edit().putString("locSynced", JSONObject().put("a", rig.now - 60_000).toString()).commit()
        rig.server.requests.clear()
        sync()
        assertFalse(Prefs.locFired(app).has("a"))
        assertEquals("no change sent", emptyList<String>(), rig.server.writes().filter { it.startsWith("PATCH") })
        assertEquals(false, rig.server.task("a")!!.flagOf("location_notified"))
    }

    // ---------- a notification is swiped away ----------

    @Test fun `swiping the notification away sets the place again for next time`() {
        rig.server.put(place("a"))
        sync()
        val rid = rid("a")
        val key = key("a")
        assertEquals(1, GeofenceReceiver.handle(app, listOf(rid), false, null, false))
        settle()
        assertEquals(true, rig.server.task("a")!!.flagOf("location_notified"))
        geofences.calls.clear()

        ActionReceiver.dismissed(app, "a", key)
        settle()
        assertEquals(false, rig.server.task("a")!!.flagOf("location_notified"))
        assertFalse(JSONArray(rig.tasks.cache()).getJSONObject(0).getBoolean("location_notified"))
        assertEquals("nothing left to try again", 0, Prefs.locRearm(app).length())
        // After an alert Tick no longer knows for sure what Android has, so it registers everything again.
        assertTrue(geofences.calls.toString(), "add $rid" in geofences.calls)
        assertEquals(setOf(rid), geofences.registered)
        assertEquals(setOf(rid), Prefs.geoIds(app))
    }

    @Test fun `a swipe that could not be kept is tried again after the next sync`() {
        rig.server.put(serverTask("a", lat = 52.0, more = arrayOf("location_notified" to JsonPrimitive(true))))
        sync()
        assertEquals(emptyList<String>(), geofences.calls.filter { it.startsWith("add") })
        Prefs.markLocRearm(app, "a", key("a"))
        Prefs.markLocRearm(app, "other", "1|2|3|enter")
        sync()
        assertEquals(false, rig.server.task("a")!!.flagOf("location_notified"))
        assertEquals(0, Prefs.locRearm(app).length())
        assertTrue(geofences.calls.toString(), geofences.calls.any { it == "add a#${key("a")}" })
    }

    @Test fun `a swipe for a task that is done changes nothing`() {
        rig.server.put(place("a"))
        sync()
        rig.tasks.done("a")
        rig.server.requests.clear()
        ActionReceiver.dismissed(app, "a", key("a"))
        assertEquals(emptyList<String>(), rig.server.writes())
        assertEquals(0, Prefs.locRearm(app).length())
    }

    // ---------- the feature is started, stopped, switched off ----------

    @Test fun `starting place alerts makes the channel and registers the places`() {
        rig.server.put(place("a"))
        runBlocking { rig.engine.sync(Parts.TASKS) }
        settle()
        geofences.calls.clear()
        // As after "Force stop": Android dropped the PendingIntent and with it every geofence.
        Geo.intentAlive(app).let { assertTrue(it) }
        android.app.PendingIntent.getBroadcast(app, LegacyInvariants.GEOFENCES, Intent(app, GeofenceReceiver::class.java), android.app.PendingIntent.FLAG_NO_CREATE or android.app.PendingIntent.FLAG_MUTABLE)!!.cancel()
        assertFalse(Geo.intentAlive(app))

        LegacyLocation.startPlaces(app)
        settle()
        assertNotNull(app.getSystemService(NotificationManager::class.java).getNotificationChannel("locatie"))
        assertEquals(listOf("remove all", "add ${rid("a")}"), geofences.calls)
        assertEquals(GeoLog.Why.LOST, log().last { it.getString("kind") == GeoLog.REG }.getString("why"))
        assertEquals("the road switch is off: no subscription", emptyList<String>(), activities.calls)

        geofences.calls.clear()
        LegacyLocation.resumed(app)
        settle()
        assertEquals("they stand: nothing to do", emptyList<String>(), geofences.calls)
    }

    @Test fun `with the road switch on, starting subscribes to driving and cycling, except in the Google Play build`() {
        Prefs.setRoadOn(app, true)
        LegacyLocation.startPlaces(app)
        assertEquals(subscribe, activities.calls)
        LegacyLocation.setRoad(app, false)
        assertEquals(subscribe + "unsubscribe", activities.calls)
        assertFalse(Prefs.roadOn(app))
        LegacyLocation.setRoad(app, true)
        assertEquals(subscribe + "unsubscribe" + subscribe, activities.calls)
    }

    @Test fun `on the road ends when the account goes, whatever way, and starts again after a login`() {
        val token = Prefs.token(app)
        Prefs.setRoadOn(app, true)
        LegacyLocation.startPlaces(app)
        val ended = if (BuildConfig.PLAY_STORE) emptyList() else listOf("unsubscribe")
        for (mayReturn in listOf(false, true)) {
            activities.calls.clear()
            app.getSharedPreferences("tick", android.content.Context.MODE_PRIVATE).edit().remove("token").commit()
            LegacyLocation.accountWiped(app, mayReturn)
            assertEquals(ended, activities.calls)
            assertTrue("the switch belongs to the phone", Prefs.roadOn(app))
            LegacyLocation.startPlaces(app)
            assertEquals("nobody is logged in: not started", ended, activities.calls)

            app.getSharedPreferences("tick", android.content.Context.MODE_PRIVATE).edit().putString("token", token.ifEmpty { "tick_x" }).commit()
            LegacyLocation.loggedIn(app)
            assertEquals(ended + subscribe, activities.calls)
        }
        activities.calls.clear()
        Prefs.setRoadOn(app, false)
        LegacyLocation.loggedIn(app)
        assertEquals("the switch is off", emptyList<String>(), activities.calls)
    }

    @Test fun `switched off, the geofences, the alarm and the subscription go and nothing sets them again`() {
        val soon = nl.detussenpartij.tick.core.model.IsoTime.format(System.currentTimeMillis() + 60 * 60_000L)
        // "Only when everything fits": the place is watched from the task's time on, so an alarm is set for then.
        rig.server.put(place("b"), serverTask("a", lat = 51.0, more = arrayOf("remind_at" to JsonPrimitive(soon), "conditions" to JsonPrimitive("all"))))
        Prefs.setRoadOn(app, true)
        sync()
        LegacyLocation.startPlaces(app)
        settle()
        assertEquals(setOf(rid("b")), geofences.registered)
        assertEquals("the alarm of condall", 1, shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.size)
        assertEquals(subscribe, activities.calls)

        switchPlaces(false)
        geofences.calls.clear()
        activities.calls.clear()
        LegacyLocation.stopPlaces(app)
        settle()
        assertEquals(emptySet<String>(), geofences.registered)
        assertTrue(geofences.calls.toString(), geofences.calls.all { it == "remove all" })
        assertEquals("", Prefs.geoSig(app))
        assertEquals(listOf("unsubscribe"), activities.calls)
        assertEquals("no alarm of condall left", 0, shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.size)

        // A sync, the phone restarting, the app coming back, the 15-minute job, a late geofence: nothing.
        geofences.calls.clear()
        activities.calls.clear()
        sync()
        BootReceiver.restart(app, true)
        LegacyLocation.resumed(app)
        LegacyLocation.periodic(app)
        settle()
        assertEquals(emptyList<String>(), geofences.calls.filter { it.startsWith("add") })
        assertEquals(emptyList<String>(), activities.calls)
        assertEquals(0, GeofenceReceiver.handle(app, listOf(rid0("b")), false, null, false))
        assertEquals(0, shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.size)
        assertEquals("", Prefs.geoSig(app))
        // And the server hears that location is off for this phone.
        assertEquals("off", JSONObject(rig.server.requests.last { it.url.endsWith("/api/device") }.body!!).getString("location"))

        // Switched on again: everything comes back.
        switchPlaces(true)
        LegacyLocation.startPlaces(app)
        settle()
        assertTrue(geofences.calls.toString(), geofences.calls.any { it.startsWith("add") })
        assertEquals(subscribe, activities.calls)
    }

    // ---------- a restart of the phone, an update of the app ----------

    @Test fun `after a restart the places are registered from what the phone had, then after a sync`() {
        rig.server.put(place("a"))
        sync()
        geofences.calls.clear()
        Prefs.setRoad(app, "car", 1L, "{}")
        rig.server.put(place("b", lat = 51.0))
        rig.server.requests.clear()

        restart(false)
        assertEquals("a road state from before the restart no longer counts", "", Prefs.roadMode(app))
        assertEquals(listOf("remove all", "add ${rid("a")}"), geofences.calls)
        assertEquals(GeoLog.Why.START, log().last { it.getString("kind") == GeoLog.REG }.getString("why"))
        assertEquals("no network asked for", emptyList<String>(), rig.server.lines())

        geofences.calls.clear()
        restart(true)
        assertTrue(rig.server.lines().toString(), "GET /api/tasks" in rig.server.lines())
        assertTrue(geofences.calls.toString(), geofences.calls.any { it == "add ${rid("b")}" })
    }

    @Test fun `the restart receiver is in the manifest for a restart and an update, the others are not open to other apps`() {
        val pm = app.packageManager
        for (action in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            val found = pm.queryBroadcastReceivers(Intent(action).setPackage(app.packageName), 0).map { it.activityInfo.name }
            assertTrue("$action: $found", "nl.detussenpartij.tick.BootReceiver" in found)
        }
        val receivers = pm.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_RECEIVERS).receivers!!.associate { it.name to it.exported }
        for (name in listOf("GeofenceReceiver", "ActionReceiver", "ActivityReceiver", "CondAllAlarm", "PlaceCheck\$Receiver")) {
            assertEquals(name, false, receivers["nl.detussenpartij.tick.$name"])
        }
        assertEquals(true, receivers["nl.detussenpartij.tick.BootReceiver"])
        // Nothing here claims tick:// links: the old app keeps them while both are installed.
        val view = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("tick://taak/a")).setPackage(app.packageName)
        assertEquals(emptyList<String>(), pm.queryIntentActivities(view, 0).map { it.activityInfo.name })
    }

    // ---------- the account goes ----------

    @Test fun `when the account is forgotten its places go, what belongs to the phone stays`() {
        rig.server.put(place("a"))
        sync()
        val e = prefs.edit()
        for (key in LegacyInvariants.WIPED) if (!prefs.contains(key)) e.putString(key, "x")
        e.putString("arrivals", """[{"at":1}]""").putBoolean("roadOn", true).commit()
        geofences.calls.clear()

        // As TickCore wires it: the repository tells when it removed an account's data.
        val hooked = LegacyRig().also { it.server.put(place("a")) }
        val repo = nl.detussenpartij.tick.core.data.TickRepository(
            hooked.accounts, hooked.store, hooked.engine, nl.detussenpartij.tick.core.account.Login(nl.detussenpartij.tick.core.net.Api(hooked.server), "Test"),
            scope = hooked.scope, io = kotlinx.coroutines.Dispatchers.Unconfined, onWiped = { SyncHooks.runAccountWiped(app) },
        )
        runBlocking {
            repo.load()
            repo.logout(agreed = 99)
        }

        for (key in LegacyInvariants.WIPED) assertFalse(key, prefs.contains(key))
        assertEquals("""[{"at":1}]""", prefs.getString("arrivals", null))
        assertTrue(prefs.getBoolean("roadOn", false))
        assertEquals("the login is of the data layer, not of this code", "tick_test", prefs.getString("token", null))
        // And Android is told: no places any more. (That leaves one line in the fresh log: nothing registered.)
        settle()
        assertEquals(listOf("remove all"), geofences.calls)
        assertEquals(emptySet<String>(), geofences.registered)
        assertEquals(GeoPlan.signature(emptyList()), Prefs.geoSig(app))
        assertEquals(0, log().single().getInt("n"))
    }

    @Test fun `the login the data layer keeps is the one the copied classes read`() {
        prefs.edit().clear().commit()
        assertEquals("", Prefs.token(app))
        PrefsAccountStore(app).save(Account("https://tick.test", "tick_abc", "u1"))
        assertEquals("tick_abc", Prefs.token(app))
        assertEquals(LegacyInvariants.PREFS, PrefsAccountStore.FILE)
    }

    // ---------- places that Android lost ----------

    @Test fun `when the app stops while the places are being set again, the next time sets them`() {
        rig.server.put(place("a"), place("b", lat = 51.0))
        sync()
        // A restart: everything is taken away, and the process is gone before Android answers.
        geofences.removeHangs = true
        BootReceiver.restart(app, false)
        settle()
        assertEquals(emptySet<String>(), geofences.registered)
        geofences.removeHangs = false
        Geo.applyFromCache(app, false)
        settle()
        assertEquals(setOf(rid("a"), rid("b")), geofences.registered)
    }

    @Test fun `also when it stops halfway a change of one place`() {
        rig.server.put(place("a"), place("b", lat = 51.0))
        sync()
        geofences.removeHangs = true
        rig.server.put(place("a", lat = 53.0))
        sync()
        assertEquals("only the changed place went", setOf(rid("b")), geofences.registered)
        geofences.removeHangs = false
        // The old place is back on the task: what was stored for it must not count any more.
        rig.server.put(place("a"))
        sync()
        assertEquals(setOf(rid("a"), rid("b")), geofences.registered)
    }

    @Test fun `without a connection a failed round sets the places again when Android dropped them`() {
        rig.server.put(place("a"))
        sync()
        geofences.registered.clear() // location was switched off: GeofenceReceiver wiped the signature
        Prefs.setGeoSig(app, null)
        rig.server.offline = true
        sync()
        assertEquals(setOf(rid("a")), geofences.registered)
    }

    @Test fun `every time the app comes to the front the places are looked at`() {
        rig.server.put(place("a"))
        sync()
        rig.server.offline = true
        repeat(2) {
            geofences.registered.clear()
            Prefs.setGeoSig(app, null)
            SyncHooks.runAppFront(app)
            settle()
            assertEquals(setOf(rid("a")), geofences.registered)
        }
        geofences.calls.clear()
        SyncHooks.runAppFront(app)
        settle()
        assertEquals("nothing changed: Android is not asked", emptyList<String>(), geofences.calls)
    }

    @Test fun `a trip asks for a location only when there is a place to arrive at`() {
        var asked = 0
        Road.testLocation = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(FusedLocationProviderClient::class.java)) { _, _, _ ->
            asked++
            Tasks.forResult<Location>(Location("test").apply { latitude = 50.0; longitude = 4.9; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
        } as FusedLocationProviderClient
        Prefs.setRoadOn(app, true)
        fun enter() = Thread { Road.enter(app, "car", System.currentTimeMillis()) }.run { start(); join() }

        enter()
        rig.server.put(place("leaving", trigger = "exit"), serverTask("nowhere"))
        sync()
        enter()
        assertEquals("nothing to arrive at", 0, asked)
        assertEquals("car", Prefs.roadMode(app))
        rig.server.put(place("a"))
        sync()
        enter()
        assertEquals(1, asked)
    }

    // ---------- the 15-minute job ----------

    @Test fun `the job's safety net does nothing without a login and asks no location without arrival places`() {
        rig.server.put(place("a", trigger = "exit"))
        sync()
        Prefs.setNetOutside(app, JSONObject().put("a", "k"))
        prefs.edit().remove("token").commit()
        LegacyLocation.periodic(app)
        assertEquals(1, Prefs.netOutside(app).length())

        prefs.edit().putString("token", "tick_test").commit()
        LegacyLocation.periodic(app)
        assertEquals("only leaving places: nothing to watch", 0, Prefs.netOutside(app).length())
        assertTrue(log().none { it.getString("kind") == GeoLog.NET || it.getString("kind") == GeoLog.NET_NO_FIX })
    }

    // ---------- the hooks themselves ----------

    @Test fun `the work hangs on the data layer once, however often it is installed`() {
        val before = Triple(SyncHooks.afterSync.size, SyncHooks.afterPeriodic.size, SyncHooks.accountWiped.size)
        LegacyLocation.install()
        LegacyLocation.install()
        assertEquals(before, Triple(SyncHooks.afterSync.size, SyncHooks.afterPeriodic.size, SyncHooks.accountWiped.size))
        assertTrue(before.first >= 1 && before.second >= 1 && before.third >= 1)

        // Only a round that reached the server leads to work.
        rig.server.put(place("a"))
        runBlocking {
            SyncHooks.runAfterSync(app, SyncRound(SyncResult.Offline, Parts.TASKS, 0))
            SyncHooks.runAfterSync(app, SyncRound(SyncResult.Failed("x"), Parts.TASKS, 0))
        }
        settle()
        assertEquals(emptyList<String>(), geofences.calls)
        runBlocking { SyncHooks.runAfterSync(app, SyncRound(SyncResult.Ok, Parts.TASKS, 0)) }
        settle()
        assertEquals(listOf("remove all"), geofences.calls)
    }
}
