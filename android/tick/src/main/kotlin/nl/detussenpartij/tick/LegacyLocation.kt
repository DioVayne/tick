package nl.detussenpartij.tick

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.sync.SyncResult
import org.json.JSONArray
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The door between the features of the new app (`feature/places`, `road`, `battery`, `placecheck`) and the location
 * classes copied from the old app (`src/main/java`, package-private Java; see [LegacyInvariants]). A feature only
 * talks to this object: it starts and stops the work, and gives the Settings blocks what they show.
 *
 * What it replaces of the old app:
 * - `MainActivity.setUp()` and `onResume()` → [startPlaces] and [resumed];
 * - the location steps of `Sync.refresh` → [install] hangs [LocationSync] on "a sync finished" (`SyncHooks` in `:core`);
 * - `SafetyNet.check` in the 15-minute job → the same, on "the periodic job ran";
 * - `Api.forgetAccount` → the same, on "the data of an account was removed".
 *
 * Whether place alerts are on is asked from the user's switch itself ([Features]), not from the registry of features:
 * a geofence, the job and a restart of the phone start the app without a screen, and there the registry starts nothing.
 */
object LegacyLocation {
    private const val TAG = "Tick"

    /** The id of the notification channel of place alerts (for the phone's settings screen of that channel). */
    const val CHANNEL: String = Notify.CHANNEL

    /** How many places a phone watches at once. */
    const val MAX_PLACES: Int = GeoPlan.MAX

    /**
     * One thread for what a feature starts or stops: the copied classes read the tasks from the database (never on
     * the main thread), and one after the other keeps "on" and "off" in the order they were asked.
     */
    @Volatile var worker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "tick-places").apply { isDaemon = true } }

    /**
     * Where a feature's `start` and `stop` get the application from: they are handed no Context, and the data layer
     * holds the one of this process. Null until the app made the data layer (then there is nothing to start either).
     */
    @Volatile var application: () -> Context? = { TickCore.peek()?.context }

    private val installed = AtomicBoolean()

    // For the login of the moment it is asked: work that waits here does nothing any more once that login is over.
    private fun background(app: Context, what: String, work: () -> Unit) {
        worker.execute(
            LegacyTasks.pinSoon(app) {
                try {
                    work()
                } catch (t: Throwable) {
                    Log.w(TAG, "$what mislukt", t)
                }
            },
        )
    }

    // ---------- the hooks on the data layer ----------

    /**
     * Hangs the location work on the data layer. Called when the app's list of features is made (the `init` of the
     * features), so in every start of the process, also one without a screen. Safe to call more than once.
     */
    fun install() {
        if (!installed.compareAndSet(false, true)) return
        SyncHooks.afterSync += { context, round ->
            withContext(Dispatchers.IO) { if (round.result == SyncResult.Ok) LocationSync.afterSync(context, round.startedAt) else restoreLost(context.applicationContext) }
        }
        SyncHooks.afterPeriodic += { context -> withContext(Dispatchers.IO) { periodic(context) } }
        SyncHooks.appFront += { context -> resumed(context) }
        SyncHooks.accountWiped += { context -> if (taken) Prefs.wipeOwnData(context) else accountWiped(context, mayReturn) }
        SyncHooks.keyReplaced += { context -> keyReplaced(context) }
        SyncHooks.loggedIn += { context -> loggedIn(context) }
    }

    /**
     * A round that did not reach the server. What the server has is not known then, but places Android dropped (location
     * was switched off, [GeofenceReceiver] wiped the signature) are set again from what the phone has.
     */
    private fun restoreLost(app: Context) {
        if (Prefs.geoSig(app).isEmpty() && Geo.active(app)) Geo.applyFromCache(app, false)
    }

    /** The 15-minute job ran: the safety net for arrivals Android did not report. Blocks (a location, the network). */
    fun periodic(context: Context) {
        val app = context.applicationContext
        if (Prefs.token(app).isEmpty()) return
        SafetyNet.check(app)
    }

    /**
     * The data of an account was removed from the phone (logout, a revoked key, another login): what the phone kept
     * about its places goes too, and so do the geofences. The measurements of how late notifications came and the
     * switch of "on time on the road" belong to the phone and stay (the rules of `wipeAccountData` in the old app).
     * After a revoked key ([mayReturn]) the draft of Quick add and the ticked calendars of this phone stay too: they
     * are for the same person, and go when somebody else logs in.
     *
     * Not at the takeover (`Wiped.taken`): the app before this one took the places and its own data of the person before
     * away itself, and what stands there is of the new person. Then only [Prefs.wipeOwnData].
     */
    fun accountWiped(context: Context, mayReturn: Boolean = false) {
        val app = context.applicationContext
        // Driving and cycling are followed for somebody who is logged in; [loggedIn] starts it again.
        if (Road.available()) Road.end(app)
        Prefs.wipeAccountData(app, mayReturn)
        Geo.forget(app)
    }

    /**
     * The same person logged in again. The server dropped the state of this phone (Settings, Devices) together with
     * the old key: it hears it again. The ticked calendars stay ticked and go up once more under the new key: the
     * server moved them there when the old key went along, and has none of them for this key when it did not.
     */
    fun keyReplaced(context: Context) {
        val app = context.applicationContext
        Prefs.setDeviceStatus(app, "", 0)
        Prefs.phoneCals(app).let { if (it.isNotEmpty()) Prefs.setPhoneCals(app, it, true) }
        // Which calendars in Tick are of this login: its new key may have others.
        Prefs.setPhoneCalsOwn(app, null)
    }

    /** Somebody logged in: "on time on the road" starts again when it is switched on (the places follow the first sync). */
    fun loggedIn(context: Context) {
        val app = context.applicationContext
        background(app, "Onderweg na inloggen") { Road.subscribe(app) }
    }

    // ---------- place alerts (feature/places) ----------

    /**
     * The app is on the screen and place alerts are on: what `MainActivity.setUp()` and `onResume()` did. The channel
     * exists; the places are registered with Android again when they may be gone (after "Force stop") or were never
     * set; and the subscription of "on time on the road" stands.
     */
    fun startPlaces() {
        application()?.let(::startPlaces)
    }

    /** The language of the app changed: the notification channel gets its name in the new one. */
    fun nameChannel() {
        val app = application() ?: return
        background(app, "Kanaal hernoemen") { Notify.ensureChannel(app) }
    }

    fun startPlaces(context: Context) {
        val app = context.applicationContext
        background(app, "Plekmeldingen starten") {
            Notify.ensureChannel(app)
            refreshGeofences(app)
            Road.subscribe(app)
        }
        watchPlaces(app)
    }

    /**
     * Place alerts were switched off: the geofences, the alarm of "only when everything fits" and the subscription of
     * "on time on the road" go. Notifications that are already on the screen stay.
     */
    fun stopPlaces() {
        application()?.let(::stopPlaces)
    }

    fun stopPlaces(context: Context) {
        val app = context.applicationContext
        background(app, "Plekmeldingen stoppen") {
            // The switch is off, so this takes every geofence away (Geo.active) and cancels the alarm.
            Geo.apply(app, JSONArray(), true)
            Road.unsubscribe(app)
        }
        synchronized(watchLock) {
            watching?.cancel()
            watching = null
        }
    }

    // ---------- a place set on this phone ----------

    private val watchLock = Any()
    private var watching: Job? = null

    /** How long [watchPlaces] waits after the last change; a test makes it short. */
    @Volatile var watchDelayMs: Long = 500L

    /** Registers the places with Android from what the phone has; a test counts the calls. */
    @Volatile var applyPlaces: (Context) -> Unit = { app -> if (Geo.active(app)) Geo.applyFromCache(app, false, GeoLog.Why.CHANGED) }

    /** What of a task decides where and when the phone watches: a change in any of it sets the places again, and takes away alerts that no longer hold. */
    private data class Watched(val id: String, val place: String, val notified: Boolean, val remindAt: Long?, val wait: Boolean, val conditions: String?, val turn: String?)

    /**
     * A task got a place on this phone (the composer, the detail panel), another radius, or lost its place: the
     * places are registered with Android from what the phone has, a moment later, without waiting for the server.
     * A synced place is registered by [LocationSync] after its round, but without a connection that round never
     * ends well, and a place chosen then must notify all the same. `Geo.apply` only talks to Android when the set
     * of places really changed, so following every change costs little.
     */
    private fun watchPlaces(app: Context) {
        synchronized(watchLock) {
            if (watching?.isActive == true) return
            watching = LegacyTasks.of(app).follow { open ->
                open
                    .map { tasks ->
                        tasks.filter { it.location != null }.map {
                            Watched(it.id, it.json["location"].toString(), it.locationNotified, it.remindAt?.toEpochMilli(), it.condWait, it.json["conditions"]?.toString() + "|" + it.json["trigger_at"]?.toString(), it.repeat?.at)
                        }
                    }
                    .distinctUntilChanged()
                    // What the phone had when the watching began is set by startPlaces itself.
                    .drop(1)
                    .collectLatest {
                        delay(watchDelayMs)
                        background(app, "Oude plekmeldingen opruimen") { Notify.sweep(app) }
                        background(app, "Plekken na een wijziging") { applyPlaces(app) }
                    }
            }
        }
    }

    /**
     * Back on the screen (from the phone's settings, perhaps with a permission more or less, or with location switched
     * on again): as `onResume()` did. Runs every time the app comes to the front (`SyncHooks.appFront`).
     */
    fun resumed(context: Context) {
        val app = context.applicationContext
        background(app, "Plekken bijwerken") { refreshGeofences(app) }
    }

    /** A permission was just given: register every place with Android now. */
    fun permissionsChanged(context: Context) {
        val app = context.applicationContext
        background(app, "Plekken aanmelden") {
            if (Geo.active(app)) Geo.applyFromCache(app, true)
            Road.subscribe(app)
        }
    }

    private fun refreshGeofences(app: Context) {
        if (!Features.on(app, Features.PLACES)) return
        if (!Geo.permitted(app)) {
            // Permission is gone: Android threw the geofences away, but the signature stayed. Wipe it, so the first
            // time after it is given back sets everything again.
            Prefs.setGeoSig(app, null)
            return
        }
        if (!Geo.intentAlive(app)) {
            // After "Force stop" Android has dropped the PendingIntent and with it every geofence.
            Prefs.setGeoSig(app, null)
            Geo.applyFromCache(app, true, GeoLog.Why.LOST)
        } else {
            Geo.applyFromCache(app, Prefs.geoSig(app).isEmpty())
        }
    }

    /** What the Settings block of place alerts shows. */
    data class PlacesState(
        /** Notifications of Tick are allowed. */
        val notifications: Boolean,
        /** The channel of place alerts is switched off in the phone's settings. */
        val channelBlocked: Boolean,
        /** Precise location is allowed. */
        val fine: Boolean,
        /** "Allow all the time" is chosen. */
        val background: Boolean,
        /** Location is switched on on the phone (quick settings); without it no geofence fires. */
        val systemLocation: Boolean,
        /** Tasks with a place that did not fit in what a phone watches at once ([MAX_PLACES]). */
        val skipped: Int = 0,
        /** How late arrival notifications came: all of them, by car and by bike; null without measurements. */
        val arrivals: Arrivals? = null,
        val car: Arrivals? = null,
        val bike: Arrivals? = null,
    ) {
        /** Everything place alerts need is there. */
        val complete: Boolean get() = notifications && !channelBlocked && fine && background && systemLocation
    }

    /** [count] arrival notifications came [avgLate] m inside the circle on average (negative: before it). */
    data class Arrivals(val count: Int, val avgLate: Double)

    /** Reads [PlacesState]. Reads the database for [PlacesState.skipped]: off the main thread. */
    suspend fun placesState(context: Context): PlacesState = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val arrivals = Prefs.arrivals(app)
        val skipped = try {
            GeoPlan.plan(JSONArray(LegacyTasks.of(app).cache()), Prefs.locFired(app), GeoPlan.MAX, emptyMap(), "").skipped
        } catch (_: Exception) {
            0
        }
        permissions(app).copy(
            skipped = skipped,
            arrivals = summary(arrivals, null),
            car = summary(arrivals, "car"),
            bike = summary(arrivals, "bike"),
        )
    }

    /** The permissions only, without the database: cheap enough for the main thread. */
    fun permissions(context: Context): PlacesState = PlacesState(
        notifications = DeviceStatus.notificationsOk(context),
        channelBlocked = Notify.channelBlocked(context),
        fine = granted(context, Manifest.permission.ACCESS_FINE_LOCATION),
        background = granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION),
        systemLocation = context.getSystemService(LocationManager::class.java)?.isLocationEnabled == true,
    )

    /** How this phone is called where people see it ("Pixel 10"), as the list of devices has it. */
    fun deviceName(manufacturer: String?, model: String?): String = DeviceStatus.deviceName(manufacturer, model)

    private fun summary(arrivals: String, mode: String?): Arrivals? {
        val s = ArrivalStats.summary(arrivals, mode)
        return if (s.count == 0) null else Arrivals(s.count, s.avgLate)
    }

    private fun granted(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** The newest lines of the log of place alerts, newest first, as text for the screen. */
    suspend fun logText(context: Context): String = withContext(Dispatchers.IO) { GeoLogView.shown(context.applicationContext) }

    /** Copies the whole log to the clipboard and says so. On the main thread (it shows a toast). */
    fun copyLog(context: Context) = GeoLogView.copy(context)

    // ---------- on time on the road (feature/road) ----------

    /** What the Settings block of "on time on the road" shows. */
    data class RoadState(
        /** The user switched it on. */
        val on: Boolean,
        /** Place alerts themselves work (permissions, and the feature is on). */
        val places: Boolean,
        /** "Physical activity" is allowed. */
        val activity: Boolean,
        /** How much bigger (m, rounded to 50) the circles get by car and by bike. */
        val carMargin: Int = 0,
        val bikeMargin: Int = 0,
    )

    /** Is "on time on the road" in this build? Not in the Google Play build. */
    fun roadAvailable(): Boolean = Road.available()

    /** Reads what the phone kept: off the main thread. */
    suspend fun roadState(context: Context): RoadState = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val arrivals = Prefs.arrivals(app)
        RoadState(
            on = Prefs.roadOn(app),
            places = Geo.active(app),
            activity = Road.permitted(app),
            carMargin = round50(RoadPlan.margin(arrivals, "car")),
            bikeMargin = round50(RoadPlan.margin(arrivals, "bike")),
        )
    }

    private fun round50(m: Double): Int = (Math.round(m / 50) * 50).toInt()

    /** The user's switch: on subscribes to driving and cycling, off ends that and makes the circles normal again. */
    fun setRoad(context: Context, on: Boolean) {
        val app = context.applicationContext
        Prefs.setRoadOn(app, on)
        background(app, "Onderweg ${if (on) "aan" else "uit"}") { if (on) Road.subscribe(app) else Road.unsubscribe(app) }
    }

    /** The feature is gone from the app: the subscription ends; the user's choice is kept. */
    fun stopRoad() {
        val app = application()?.applicationContext ?: return
        background(app, "Onderweg stoppen") { Road.unsubscribe(app) }
    }

    // ---------- battery (feature/battery) ----------

    /** What the Settings block about the battery shows. */
    data class BatteryState(
        /** Android does not slow Tick down in the background. */
        val unrestricted: Boolean,
        /** This build may ask Android directly; the Google Play build only explains and opens the app's settings. */
        val canPrompt: Boolean,
        /** The brand as the phone names it, and the text resource with the steps for that brand. */
        val brand: String,
        val steps: Int,
    )

    fun batteryState(context: Context): BatteryState =
        BatteryState(Battery.unrestricted(context), Battery.canPrompt(), Battery.brandName(), Battery.steps())

    /** Asks Android for the exemption (in the Google Play build: opens the app's settings, with a hint). */
    fun askBattery(activity: Activity): Boolean = Battery.ask(activity)

    /** The app's page in the phone's settings (Battery is there), with a short hint. */
    fun openBatterySettings(activity: Activity) = Battery.openAppSettings(activity)

    // ---------- test notification (feature/placecheck) ----------

    /** How the last test notification went. */
    enum class PlaceCheckResult { NONE, WAITING, ARRIVED, BLOCKED, MISSING }

    /** @property lateSeconds how many seconds late it came, @property locked whether the screen was locked then (both for ARRIVED). */
    data class PlaceCheckState(val result: PlaceCheckResult, val lateSeconds: Long = 0, val locked: Boolean = false)

    /** Reads what the phone kept: off the main thread. */
    suspend fun placeCheckState(context: Context): PlaceCheckState = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        PlaceCheckState(
            result = PlaceCheckResult.valueOf(PlaceCheck.result(app).name),
            lateSeconds = PlaceCheck.lateSeconds(app),
            locked = PlaceCheck.locked(app),
        )
    }

    /** Plans the test notification 15 seconds from now, and says so. On the main thread (it shows a toast). */
    fun schedulePlaceCheck(context: Context) = PlaceCheck.schedule(context)

    /** The feature went off: a test that is still waiting does not come. */
    fun cancelPlaceCheck() {
        application()?.let(PlaceCheck::cancel)
    }
}
