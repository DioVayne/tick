package nl.detussenpartij.tick.feature.drive

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.drive.DriveDetector
import nl.detussenpartij.tick.core.drive.DriveFix
import nl.detussenpartij.tick.core.drive.DrivePoint
import nl.detussenpartij.tick.core.drive.DriveRules

/**
 * Whether you drive, as the app knows it now: the state of public/driveview.js (`S`). One for the process, so the
 * watching (the shell) and the screen see the same drive, and a rotation does not start a drive anew.
 */
internal object DriveState {
    private const val PREFS = "tick-drive"
    private const val SNOOZE = "snooze"

    private const val WARNED = "no-fix-told"

    /** How often the detector hears the time when no location comes (standing still often gives none). */
    const val TICK_MS = 15_000L

    /** Watching this long without one location: something is wrong, and the person is told (`NO_FIX_MS`). */
    const val NO_FIX_MS = 60_000L

    private var detector = DriveDetector()
    private var snoozed = false
    private val shown = MutableStateFlow(false)
    private val where = MutableStateFlow<DrivePoint?>(null)

    /** A drive is going on and "Not now" was not tapped for it (`active`). */
    val active: StateFlow<Boolean> = shown

    /** Where the phone is, from the last precise location; null until one came. */
    val position: StateFlow<DrivePoint?> = where

    /** The driving screen was opened for this drive. */
    private var opened = false

    /**
     * May the driving screen open by itself? Once for a drive: who left it with Back does not get it again when the
     * phone is turned.
     */
    @Synchronized
    fun opens(): Boolean = (shown.value && !opened).also { if (it) opened = true }

    private var gotFix = false
    private var watchedSince = 0L
    private val silent = MutableStateFlow(false)

    /**
     * The phone gives no location although Tick may use it, so driving mode cannot work: time to say so (`checkNoFix`
     * in driveview.js). Told once, and again only after locations came in between. [noFixSeen] puts it away.
     */
    val noFix: StateFlow<Boolean> = silent

    /** The clock; a test sets its own. */
    @Volatile var clock: () -> Long = System::currentTimeMillis

    /**
     * Where the locations come from while the app is shown: every location goes to the function given, and closing
     * what comes back stops them. A test puts its own in.
     */
    @Volatile var locations: (Context, (DriveFix) -> Unit) -> AutoCloseable = ::fusedLocations

    /** A location of the phone (`onFix`). */
    @Synchronized
    fun fix(context: Context, fix: DriveFix) {
        if (!gotFix) {
            gotFix = true
            silent.value = false
            // It works (again): a next time without locations is told anew.
            prefs(context).let { if (it.contains(WARNED)) it.edit().remove(WARNED).apply() }
        }
        if (fix.accuracy <= DriveRules.MAX_ACCURACY) where.value = DrivePoint(fix.lat, fix.lng)
        val changed = detector.update(fix)
        // "Not now" lasts as long as the drive does: remember the last moment of driving with the screen away.
        if (snoozed && detector.driving) prefs(context).edit().putLong(SNOOZE, clock()).apply()
        if (changed) changed(context)
    }

    /** No location for a while: the detector still notices that the drive is over. */
    @Synchronized
    fun tick(context: Context) {
        if (detector.tick(clock())) changed(context)
        if (gotFix || watchedSince == 0L || clock() - watchedSince < NO_FIX_MS) return
        val prefs = prefs(context)
        if (prefs.getBoolean(WARNED, false)) return
        prefs.edit().putBoolean(WARNED, true).apply()
        silent.value = true
    }

    /** The person read that no location comes. */
    fun noFixSeen() {
        silent.value = false
    }

    private fun changed(context: Context) {
        val prefs = prefs(context)
        if (detector.driving) {
            snoozed = DriveRules.snoozeValid(prefs.getLong(SNOOZE, 0L).takeIf { it > 0 }, clock())
        } else {
            snoozed = false
            opened = false
            prefs.edit().remove(SNOOZE).apply()
        }
        shown.value = detector.driving && !snoozed
    }

    /** "Not now": off for this drive; at the next drive it comes back (`notNow`). */
    @Synchronized
    fun notNow(context: Context) {
        snoozed = true
        prefs(context).edit().putLong(SNOOZE, clock()).apply()
        shown.value = false
    }

    /** Forgets the drive (the feature was switched off, a test starts). */
    @Synchronized
    fun reset() {
        detector = DriveDetector()
        snoozed = false
        opened = false
        gotFix = false
        watchedSince = 0L
        silent.value = false
        shown.value = false
        where.value = null
    }

    /**
     * Reads what is kept of driving mode, before [watch]: the first location may come at once, on the main thread, and
     * Android keeps a file it read once. Off the main thread.
     */
    fun ahead(context: Context) {
        prefs(context).contains(WARNED)
    }

    /**
     * Watches for as long as what comes back is not closed: the phone's locations and, every [TICK_MS], the time.
     * Null when Tick may not use the location: driving mode never asks for it out of the blue.
     */
    fun watch(context: Context, scope: CoroutineScope): AutoCloseable? {
        val app = context.applicationContext
        if (!mayLocate(app)) return null
        val stop = try {
            locations(app) { fix(app, it) }
        } catch (_: RuntimeException) {
            return null
        }
        synchronized(this) { watchedSince = clock() }
        val timer = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                tick(app)
            }
        }
        return AutoCloseable {
            timer.cancel()
            synchronized(this) { watchedSince = 0L }
            try {
                stop.close()
            } catch (_: Exception) {
                // Stopping must never bring the app down.
            }
        }
    }

    /** May Tick use the phone's location? Driving mode never asks for it itself. */
    fun mayLocate(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** The phone's locations, precise and every few seconds, as `watchPosition` with `enableHighAccuracy` gives them. */
@SuppressLint("MissingPermission")
private fun fusedLocations(context: Context, onFix: (DriveFix) -> Unit): AutoCloseable {
    val client = LocationServices.getFusedLocationProviderClient(context)
    val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            for (l in result.locations) {
                onFix(DriveFix(l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy.toDouble() else Double.NaN, if (l.hasSpeed()) l.speed.toDouble() else null, l.time))
            }
        }
    }
    client.requestLocationUpdates(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000L).setMinUpdateIntervalMillis(2000L).build(), callback, Looper.getMainLooper())
    return AutoCloseable { client.removeLocationUpdates(callback) }
}
