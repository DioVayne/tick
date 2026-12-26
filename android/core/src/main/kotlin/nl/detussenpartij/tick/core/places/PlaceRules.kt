package nl.detussenpartij.tick.core.places

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A point with a circle around it: one place of a task, or what the chooser has in hand. [radius] in metres. */
data class Spot(val name: String, val lat: Double, val lng: Double, val radius: Int)

/** A favourite place of the user (`GET /api/places`). A task keeps a copy, so changing one does not touch tasks. */
data class SavedPlace(val id: String, val name: String, val lat: Double, val lng: Double, val radius: Int) {
    val spot: Spot get() = Spot(name, lat, lng, radius)
}

/**
 * The place of a task (`location` in the task's JSON): one or more [spots] (the first is the task's own, the rest
 * are `more`), and whether Android notifies on arriving or on leaving. One notification, at the first of them.
 */
data class TaskPlace(val spots: List<Spot>, val exit: Boolean) {
    val first: Spot get() = spots.first()
    val trigger: String get() = if (exit) EXIT else ENTER

    companion object {
        const val ENTER = "enter"
        const val EXIT = "exit"
    }
}

/** An address the server found (`GET /api/geocode`): the full [name] as OpenStreetMap writes it. */
data class Found(val name: String, val lat: Double, val lng: Double)

/** A radius as text is made of: whole metres below a kilometre, else kilometres with one decimal ("1.2"). */
data class RadiusText(val metres: Int?, val km: String?)

/**
 * The rules around places that need no screen: ports of public/places.js and of the parts of public/map.js that are
 * not the map (`clampRadius`, `shortName`, the rules of "use this place"), plus the recent places of the old app's
 * Quick add (`QuickAddPlan.recentPlaces`).
 */
object PlaceRules {
    /** The limits of the radius in metres, as on the server (`RADIUS` in places.js). */
    const val RADIUS_MIN = 200
    const val RADIUS_MAX = 2000
    const val RADIUS_STEP = 50

    /** On arrival a bigger circle (by car you drive through a small one), on leaving a small one (it tells sooner). */
    const val RADIUS_ENTER = 500
    const val RADIUS_EXIT = 200

    /** A task has at most this many places (`MAX_PLACES`). */
    const val MAX_PLACES = 10

    /** Android watches at most this many places at once (`PHONE_MAX`, `GeoPlan.MAX`). */
    const val PHONE_MAX = 100

    /** How many recent places the chooser offers. */
    const val RECENT_MAX = 5

    fun defaultRadius(exit: Boolean): Int = if (exit) RADIUS_EXIT else RADIUS_ENTER

    /** To a whole step within the limits (`clampRadius` in map.js). */
    fun clampRadius(r: Double): Int = ((r / RADIUS_STEP).roundToInt() * RADIUS_STEP).coerceIn(RADIUS_MIN, RADIUS_MAX)

    /**
     * What `formatRadius` writes: "500 m", or from a kilometre on "1.2 km". The decimal is rounded as JavaScript's
     * `toFixed(1)` does (on the exact value of the number, so 1150 m is "1.1").
     */
    fun radiusText(m: Int): RadiusText =
        if (m >= 1000) RadiusText(null, BigDecimal(m / 1000.0).setScale(1, RoundingMode.HALF_UP).toPlainString()) else RadiusText(m, null)

    /**
     * The short name of an address: its first part, and when that is a house number ("38, Dorpsstraat, …") the
     * street with the number behind it (`shortName` in map.js).
     */
    fun shortName(full: String): String {
        val parts = full.split(',').map { it.trim() }
        val first = parts.getOrElse(0) { "" }
        val second = parts.getOrElse(1) { "" }
        return if (HOUSE_NUMBER.matches(first) && second.isNotEmpty()) "$second $first" else first
    }

    // /^\d+\s*[a-z]?(?:[-\s]\w+)?$/i
    private val HOUSE_NUMBER = Regex("^[0-9]+[ \\t]*[a-zA-Z]?(?:[- \\t][A-Za-z0-9_]+)?$")

    /** Are two points within 10 m of each other (`nearCenter` in map.js)? The middle of a map is never quite where it was put. */
    fun near(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Boolean =
        hypot((lng1 - lng2) * METRES_PER_DEGREE * cos(Math.toRadians(lat1)), (lat1 - lat2) * METRES_PER_DEGREE) < 10

    private const val METRES_PER_DEGREE = 111_320

    /** The place of a task from its JSON (`placesOf`), or null without one. */
    fun of(location: JsonObject?): TaskPlace? {
        val first = location?.let(::spot) ?: return null
        val more = (location["more"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::spot) }
        return TaskPlace(listOf(first) + more, exit = location.text("trigger") == TaskPlace.EXIT)
    }

    fun of(task: Task): TaskPlace? = if (task.location == null) null else of(task.json.child("location"))

    private fun spot(o: JsonObject): Spot? {
        val lat = o.number("lat") ?: return null
        val lng = o.number("lng") ?: return null
        return Spot(o.text("name").orEmpty(), lat, lng, (o.number("radius") ?: RADIUS_ENTER.toDouble()).roundToInt())
    }

    /** The `location` the server takes: `{ name, lat, lng, radius, trigger, more? }` (`use` in map.js). */
    fun toJson(place: TaskPlace): JsonObject = buildJsonObject {
        val first = place.first
        put("name", first.name)
        put("lat", first.lat)
        put("lng", first.lng)
        put("radius", first.radius)
        put("trigger", place.trigger)
        if (place.spots.size > 1) {
            put("more", buildJsonArray {
                for (s in place.spots.drop(1)) add(buildJsonObject {
                    put("name", s.name)
                    put("lat", s.lat)
                    put("lng", s.lng)
                    put("radius", s.radius)
                })
            })
        }
    }

    /**
     * How many places the phone would watch now: the places of open tasks that have not notified yet, without the
     * task [exceptId] that is being changed (`watchedPlaces`).
     */
    fun watched(tasks: List<Task>, exceptId: String?): Int =
        tasks.filter { it.id != exceptId && it.location != null && !it.done && !it.locationNotified }.sumOf { of(it)?.spots?.size ?: 0 }

    /**
     * Places of tasks, the task changed last first, each name once and without the names in [skip] (the favourites:
     * they are offered already). Each with its own radius and trigger: who chose "on leaving" often wants that again.
     * As `QuickAddPlan.recentPlaces` of the old app.
     */
    fun recent(tasks: List<Task>, skip: Collection<String>, max: Int = RECENT_MAX): List<TaskPlace> {
        val seen = skip.map { it.trim().lowercase() }.toMutableSet()
        val out = ArrayList<TaskPlace>()
        // ISO times in UTC: sorting them as text is sorting by time.
        for (t in tasks.filter { it.location != null && it.location.name.isNotBlank() }.sortedByDescending { it.json.text("updated_at").orEmpty() }) {
            val place = of(t) ?: continue
            if (!seen.add(place.first.name.trim().lowercase())) continue
            out += TaskPlace(listOf(place.first), place.exit)
            if (out.size == max) break
        }
        return out
    }

    /** All names in a row, for the detail panel: "Station, Market" (`placeNames`). */
    fun names(place: TaskPlace): String = place.spots.joinToString(", ") { it.name }
}
