package nl.detussenpartij.tick

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Looper
import android.provider.CalendarContract
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.sync.SyncHooks
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import kotlin.concurrent.thread

/**
 * The work of the copied classes (places, calendars of the phone, the state of the phone, the buttons of a
 * notification, Quick add), while somebody else logs in: before it does anything, during each of its requests, and
 * before the answers of Google Play services came in. As `SessionSweepTest` in `:core` does for the data layer.
 *
 * Whatever the moment: nothing goes out with the old key any more, no place of the old person is watched, and what the
 * phone keeps for the new one (their draft, their ticked calendars, their places, their notifications) stays as it was.
 * New background work of these classes belongs in [jobs].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacySessionTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    /** The work, as a thread of the app does it; the name says which class starts it. */
    private val jobs: Map<String, () -> Unit> = linkedMapOf(
        "the round after which the places are set (LocationSync)" to { LocationSync.afterSync(app, System.currentTimeMillis()) },
        "setting every place again (BootReceiver)" to { Geo.applyFromCache(app, true) },
        "a geofence (GeofenceReceiver)" to { GeofenceReceiver.handle(app, listOf(rid), false, null, false) },
        "a geofence that fired is taken away (Geo.removeFired)" to { Geo.removeFired(app, listOf(rid)) },
        "the safety net (the 15-minute job)" to { LegacyLocation.periodic(app) },
        "on the road (ActivityReceiver)" to { Road.enter(app, "car", System.currentTimeMillis()); Road.exit(app, "car") },
        "following trips (LegacyLocation.loggedIn)" to { Road.subscribe(app) },
        "the state of the phone (DeviceStatus)" to { DeviceStatus.report(app) },
        "the calendars of the phone (PhoneCal)" to { PhoneCal.sync(app) },
        "Complete in a notification (ActionReceiver)" to { ActionReceiver.done(app, "a", null) },
        "Complete for the time that was shown (ActionReceiver)" to { ActionReceiver.done(app, "a", "x") },
        "taking that back (ActionReceiver)" to { ActionReceiver.undo(app, "a", 0) },
        "a notification that was swiped away (ActionReceiver)" to { ActionReceiver.dismissed(app, "a", "x") },
        "a task from Quick add" to { rig.tasks.add("Call Sam", "Home", null, "{}") },
        "the draft of Quick add" to { Prefs.setQuickDraft(app, """{"title":"Of Sam"}""") },
        "the appointments for the grid of Quick add" to { rig.tasks.freshAppointments() },
        "the refresh button of the widget" to { rig.tasks.refresh() },
        "back on the screen (SyncHooks.appFront)" to { LegacyLocation.resumed(app) },
        "alerts that no longer hold (Notify.sweep)" to { Notify.sweep(app) },
        "a list that got another name (the widget)" to { LegacyWidget.follow(app) },
        "what was spoken (VoiceAdd)" to { Prefs.setVoiceKept(app, LegacyTasks.mark(app), """{"file":"of Sam"}""") },
        "a recording (VoiceAdd)" to { rig.tasks.upload("/api/voice", "audio/mp4", ByteArray(3), 100, 100) },
    )

    private lateinit var rig: LegacyRig
    private lateinit var geofences: FakeGeofences
    private lateinit var activities: FakeActivities
    private lateinit var rid: String

    private val drawThread = WidgetDraw.thread

    @Before fun setUp() {
        WidgetDraw.thread = InlineWorker
        ReflectionHelpers.callInstanceMethod<Any>(
            AppWidgetManager.getInstance(app), "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, 7), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION, Manifest.permission.READ_CALENDAR, Manifest.permission.ACTIVITY_RECOGNITION)
    }

    @After fun tearDown() {
        LegacyFakes.reset()
        WidgetDraw.thread = drawThread
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    /** The phone of Sam, with a place that is watched, a ticked calendar and a draft. */
    private fun sam() {
        settle() // what the phone before this one still had to hear
        LegacyFakes.reset()
        app.getSystemService(NotificationManager::class.java).cancelAll()
        prefs.edit().clear().commit()
        geofences = FakeGeofences()
        activities = FakeActivities()
        rig = LegacyRig()
        LegacyFakes.install(app, rig, geofences, activities)
        LegacyFakes.installPhone(app, rig)
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, FakeCalendars().calendar(1, "Work", "sam@example.com").calendar(2, "Home", "sam@example.com"))
        prefs.edit().putString("token", "tick_test").putBoolean("roadOn", true).putString("phoneCals", "1").putBoolean("phoneCalsDirty", true)
            .putString("widget_7_view", "Home").putString("widget_7_list", "l1").commit()
        rig.server.calendars = true
        rig.server.answers["PUT /api/calendar/phone"] = HttpResponse(200, """{"feeds":[{"id":"f1","cal":"1"}]}""")
        rig.server.answers["POST /api/calendar/refresh"] = HttpResponse(200, """{"feeds":[],"events":[]}""")
        rig.server.answers["POST /api/voice"] = HttpResponse(200, """{"tasks":[]}""")
        rig.server.answers["POST /api/device"] = HttpResponse(200, """{"ok":true}""")
        rig.server.answers["GET /api/lists"] = HttpResponse(200, """[{"id":"l1","name":"House"}]""")
        rig.server.put(serverTask("a", lat = 52.0), serverTask("b", lat = 51.0, trigger = "exit"))
        runBlocking { rig.repo.refresh() }
        rid = GeoPlan.requestId(GeoPlan.select(JSONArray(rig.tasks.cache()), JSONObject(), GeoPlan.MAX).first { it.id == "a" })
    }

    private var problems = ArrayList<String>()

    /** Everything of the phone that is of Alex now, to compare with later. */
    private var alex: (() -> Unit)? = null

    /** Sam's phone becomes Alex's, on a thread of its own as in the app. */
    private fun switch(name: String) {
        val from = rig.server.requests.size
        var trouble: Throwable? = null
        thread(name = "login") {
            Thread.currentThread().setUncaughtExceptionHandler { _, t -> trouble = t }
            rig.server.during = {}
            rig.server.key = "tick_alex"
            rig.server.tasks.clear()
            rig.server.put(serverTask("a", lat = 48.0, more = arrayOf("title" to JsonPrimitive("Of Alex"), "list" to JsonPrimitive("Home"))))
            rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"timeZone\":\"Europe/Amsterdam\",\"userId\":\"u2\",\"userName\":\"Alex\",\"calendarFeeds\":true};\n")
            rig.server.answers["GET /api/lists"] = HttpResponse(200, """[{"id":"l9","name":"Home"}]""")
            // A change of Sam that is still on its way: asked about, and Alex goes on.
            val login = runBlocking { rig.repo.loginWithKey("https://tick.test", "tick_alex").let { if (it is LoginResult.WouldLose) rig.repo.loginAnyway(it.unsent, it.others) else it } }
            check(login is LoginResult.Ok) { "$name: $login" }
            SyncHooks.runAccountWiped(app, false)
            // (`l9` is the id of Alex's own list Home: a drawing for Alex, who is there now, keeps the widget on it.)
            prefs.edit().putString("token", "tick_alex").putString("quickDraft", "of Alex").putString("voiceKept", "of Alex").putString("widget_7_view", "Home").putString("widget_7_list", "l9").putString("agenda", "of Alex").putString("phoneCals", "2").putBoolean("phoneCalsDirty", true)
                .putString("geoSig", "of Alex").putString("geoIds", """["a#alex"]""").putString("locFired", """{"z":"of Alex"}""").putString("deviceStatus", "of Alex").commit()
            app.getSystemService(NotificationManager::class.java).cancelAll()
            // Alex's own drawing, with a task: what the line on top was (`pendingLine`) is Alex's from here on. That of Sam says the list is empty.
            TaskWidgetProvider.updateAll(app)
        }.apply { join(20_000); check(!isAlive) { "$name: the login waits for the work of the login before it" } }
        trouble?.let { throw IllegalStateException(it.toString(), it) }
        val calls = geofences.calls.size
        val trips = activities.calls.size
        val kept = prefs.all.toMap()
        val tasks = rig.tasks.let { runBlocking { rig.store.read { tx -> tx.allTasks().map { it.raw } to tx.ops() } } }
        val requests = rig.server.requests.size
        // What was under way at the switch may arrive; nothing new may go out with Sam's key.
        rig.server.requests.subList(from, requests).filter { it.headers["Authorization"] == "Bearer tick_test" && !it.url.endsWith("/api/keys/self") }
            .forEach { problems += "$name: ${it.method} ${it.url} with the old key" }
        alex = {
            rig.server.requests.drop(requests).filter { it.headers["Authorization"] == "Bearer tick_test" }.forEach { problems += "$name: ${it.method} ${it.url} with the old key" }
            rig.server.requests.drop(requests).filter { it.method != "GET" }.forEach { problems += "$name: ${it.method} ${it.url} for the new person" }
            if (geofences.calls.size != calls) problems += "$name: places ${geofences.calls.drop(calls)}"
            if (activities.calls.size != trips) problems += "$name: trips ${activities.calls.drop(trips)}"
            val now = prefs.all
            for (key in now.keys + kept.keys) if (now[key] != kept[key]) problems += "$name: $key was ${kept[key]}, is ${now[key]}"
            val after = runBlocking { rig.store.read { tx -> tx.allTasks().map { it.raw } to tx.ops() } }
            if (after != tasks) problems += "$name: the tasks of the new person"
            if (notifications.size() != 0) problems += "$name: a notification about ${notifications.allNotifications.map { shadowOf(it).contentTitle }}"
        }
    }

    private fun check(name: String) {
        settle()
        checkNotNull(alex) { name }()
        alex = null
    }

    @Test fun `work of the login before does nothing any more, whenever somebody else logs in`() {
        for ((name, job) in jobs) {
            // Before it begins: the thread was started, and then somebody else logged in.
            sam()
            LegacyTasks.pin(app, job).let { pinned ->
                switch("$name, before it began")
                pinned.run()
                check("$name, before it began")
            }

            // Before the answers of Google Play services and Android came back.
            sam()
            LegacyTasks.pin(app, job).run()
            switch("$name, before the answers of Android")
            check("$name, before the answers of Android")

            // During each of its requests.
            sam()
            var count = 0
            rig.server.during = { count++ }
            LegacyTasks.pin(app, job).run()
            for (at in 0 until count) {
                sam()
                var seen = 0
                rig.server.during = {
                    if (seen++ == at) switch("$name, request $at of $count")
                }
                try {
                    LegacyTasks.pin(app, job).run()
                } catch (e: IllegalStateException) {
                    problems += "$name, request $at of $count: ${e.message}"
                    alex = null
                }
                rig.server.during = {}
                if (alex != null) check("$name, request $at of $count")
            }
        }
        assertEquals("", problems.distinct().take(25).joinToString("\n"))
    }

    @Test fun `the same person logging in again keeps the work going, with the new key`() {
        sam()
        val work = LegacyTasks.pin(app) { rig.tasks.add("Call Sam", null, null, "{}"); Prefs.setQuickDraft(app, "still mine") }
        rig.server.key = "tick_new"
        assertTrue(runBlocking { rig.repo.loginWithKey("https://tick.test", "tick_new") } is LoginResult.Ok)
        work.run()
        assertEquals("still mine", Prefs.quickDraft(app))
        assertTrue(rig.server.requests.last { it.method == "POST" }.let { it.headers["Authorization"] == "Bearer tick_new" && "Call Sam" in it.body.orEmpty() })
        assertTrue(rig.server.tasks.values.any { it.text("title") == "Call Sam" })
    }

    @Test fun `what starts while nobody is logged in is for nobody, also when somebody logs in meanwhile`() {
        sam()
        runBlocking { rig.repo.logout(agreed = 0) }
        val late = LegacyTasks.pin(app) { rig.tasks.add("Lost", null, null, "{}"); Prefs.setQuickDraft(app, "lost") }
        rig.server.key = "tick_test"
        assertTrue(runBlocking { rig.repo.loginWithKey("https://tick.test", "tick_test") } is LoginResult.Ok)
        val before = Prefs.quickDraft(app)
        late.run()
        assertEquals(before, Prefs.quickDraft(app))
        assertFalse(rig.server.tasks.values.any { it.text("title") == "Lost" })
        assertEquals(null, SessionMark.pinned())
    }
}
