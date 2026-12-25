package nl.detussenpartij.tick.core.drive

import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.Spot
import java.time.Instant
import java.time.ZoneId
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A point on earth. */
data class DrivePoint(val lat: Double, val lng: Double)

/**
 * One location of the phone.
 *
 * @property accuracy how far off it may be, in metres.
 * @property speed in m/s as the phone measured it, or null when it gave none.
 * @property at when it was taken (ms).
 */
data class DriveFix(val lat: Double, val lng: Double, val accuracy: Double, val speed: Double?, val at: Long)

/** The tasks of the driving view (`driveTasks`). [rest] counts the other open top-level tasks. */
data class DriveTasks(val near: List<Task>, val today: List<Task>, val rest: Int)

/**
 * Driving mode without a screen: a port of public/drive.js. Knowing that you drive from the speed of the phone's
 * locations, and which tasks then come up big.
 */
object DriveRules {
    /** From this speed (m/s, about 25 km/h) you drive. */
    const val DRIVE_SPEED = 7.0

    /** Below this (m/s, about 15 km/h) you stand still or walk; above it you still drive (a jam, a light turning green). */
    const val MOVING_SPEED = 4.0

    /** This long (ms) fast in a row before driving mode comes on. */
    const val ENTER_MS = 30_000L

    /** This long (ms) not moved and the drive is over. */
    const val EXIT_MS = 3 * 60_000L

    /** Locations less precise than this (m) do not count. */
    const val MAX_ACCURACY = 100.0

    /** Tasks with a place within this distance (m) stand under "Nearby". */
    const val NEAR_M = 3000.0

    /** The distance in metres between two points, over the globe (`distance`). */
    fun distance(a: DrivePoint, b: DrivePoint): Double {
        val rad = Math.PI / 180
        val dLat = (b.lat - a.lat) * rad
        val dLng = (b.lng - a.lng) * rad
        val h = sin(dLat / 2).pow(2) + cos(a.lat * rad) * cos(b.lat * rad) * sin(dLng / 2).pow(2)
        return 2 * 6371000 * asin(sqrt(h))
    }

    /**
     * "Not now" holds for this drive: until the drive is over, also after the app was stopped (`snoozeValid`).
     * [lastDriving] is the last moment of driving with the bar away.
     */
    fun snoozeValid(lastDriving: Long?, now: Long): Boolean = lastDriving != null && now - lastDriving < EXIT_MS

    /** The closest place of a task (the first or one of the others) with its distance in metres (`nearestPlace`). */
    fun nearest(pos: DrivePoint, places: List<Spot>): Pair<Spot, Double>? =
        places.map { it to distance(pos, DrivePoint(it.lat, it.lng)) }.minByOrNull { it.second }

    /**
     * The tasks for the screen in driving mode (`driveTasks`): open top-level tasks with a place nearby (closest
     * first) and those of today or late (earliest first).
     *
     * @param tasks the open tasks the phone has.
     * @param pos where the phone is, or null when that is not known: then nothing is nearby.
     */
    fun tasks(tasks: List<Task>, now: Instant, zone: ZoneId, pos: DrivePoint?): DriveTasks {
        val end = now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
        val open = tasks.filter { !it.done && !it.deleted && it.parentId == null }
        val near = if (pos == null) emptyList() else open
            .filter { it.location != null && !it.locationNotified }
            .mapNotNull { t -> PlaceRules.of(t)?.let { nearest(pos, it.spots) }?.let { t to it.second } }
            .filter { it.second <= NEAR_M }
            .sortedBy { it.second }
            .map { it.first }
        val nearIds = near.map { it.id }.toSet()
        val today = open.filter { t -> t.remindAt?.isBefore(end) == true && t.id !in nearIds }.sortedBy { it.remindAt }
        return DriveTasks(near, today, open.size - near.size - today.size)
    }
}

/**
 * Keeps track of whether you drive (`createDetector`). [update] gets every location, [tick] the time when no
 * location comes for a while (standing still often gives none). Both say true when the state flipped.
 */
class DriveDetector {
    private var prev: Triple<Double, Double, Long>? = null
    private var fastSince: Long? = null
    private var lastMoving = 0L

    var driving: Boolean = false
        private set

    fun tick(now: Long): Boolean {
        if (!driving || now - lastMoving < DriveRules.EXIT_MS) return false
        driving = false
        fastSince = null
        return true
    }

    fun update(fix: DriveFix): Boolean {
        // NaN is not precise either (`!(accuracy <= MAX_ACCURACY)`).
        if (!(fix.accuracy <= DriveRules.MAX_ACCURACY)) return tick(fix.at)
        // The phone's own speed when there is one, else from the location before (at least a second between them).
        var v = fix.speed?.takeIf { it >= 0 }
        val before = prev
        if (v == null && before != null && fix.at - before.third >= 1000) {
            v = DriveRules.distance(DrivePoint(before.first, before.second), DrivePoint(fix.lat, fix.lng)) / ((fix.at - before.third) / 1000.0)
        }
        prev = Triple(fix.lat, fix.lng, fix.at)
        if (v == null) return tick(fix.at)
        if (v >= DriveRules.MOVING_SPEED) lastMoving = fix.at
        if (v >= DriveRules.DRIVE_SPEED) {
            val since = fastSince ?: fix.at.also { fastSince = it }
            if (!driving && fix.at - since >= DriveRules.ENTER_MS) {
                driving = true
                return true
            }
            return false
        }
        if (!driving) fastSince = null // not on yet: it must be fast for half a minute in a row
        return tick(fix.at)
    }
}
