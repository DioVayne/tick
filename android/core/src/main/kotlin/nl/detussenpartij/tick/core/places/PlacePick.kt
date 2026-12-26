package nl.detussenpartij.tick.core.places

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import kotlin.math.roundToInt

/**
 * What a screen that picks a place has in hand: the state of `buildScreen` in public/map.js, without the map. The web
 * app's "pin" is [spot] here: the place that is being chosen, from a favourite, a recent place, an address that was
 * found, the phone's own location or the pin of the map ([under]). Every change gives a new value, so the screen keeps it across a rotation and
 * a stopped process ([encode] and [decode]).
 *
 * @property spot the place in hand, or null while none is chosen (or after "Another place").
 * @property exit notify on leaving instead of on arriving.
 * @property radius the circle around [spot], in metres.
 * @property radiusChosen the radius was set on purpose (by hand, or by a place that brings its own): changing
 *   between arriving and leaving then leaves it alone. Until then it follows the default of the choice.
 * @property others the other places of the task ("Also at").
 * @property favourite the id of the favourite [spot] was taken from.
 * @property auto what a place under the pin is called once the map is pushed away from [spot] (`autoName`): the address
 *   that was searched for last, or the name the task's place came with; empty: it has no name of its own.
 * @property left where the pin stood at "Another place" (`lastAdded`): as long as it is still there, it is no new place.
 */
data class PlacePick(
    val spot: Spot? = null,
    val exit: Boolean = false,
    val radius: Int = PlaceRules.RADIUS_ENTER,
    val radiusChosen: Boolean = false,
    val others: List<Spot> = emptyList(),
    val favourite: String? = null,
    val auto: String = "",
    val left: Point? = null,
) {
    /** A point on the map. */
    data class Point(val lat: Double, val lng: Double)

    /** The place in hand with the circle as it is set now (`pinSpot`). */
    val current: Spot? get() = spot?.copy(radius = radius)

    /** "On arrival" or "On leaving" (`setTrigger`): the radius follows the default until it was chosen. */
    fun trigger(exit: Boolean): PlacePick = copy(exit = exit, radius = if (radiusChosen) radius else PlaceRules.defaultRadius(exit))

    /** The slider: from now on the radius is the user's own, and the place is no longer the favourite as saved. */
    fun radius(metres: Double): PlacePick = copy(radius = PlaceRules.clampRadius(metres), radiusChosen = true, favourite = null)

    /** A favourite brings its own radius (`favChip`). */
    fun favourite(place: SavedPlace): PlacePick = copy(spot = place.spot, radius = place.radius, radiusChosen = true, favourite = place.id)

    /** A recent place brings its radius and whether it was on arriving or leaving, as in the old app's Quick add. */
    fun recent(place: TaskPlace): PlacePick =
        copy(spot = place.first, radius = place.first.radius, radiusChosen = true, exit = place.exit, favourite = null, auto = place.first.name)

    /** An address from the search (`pick`): its short name, the radius stays. */
    fun found(place: Found): PlacePick = PlaceRules.shortName(place.name).let { here(it, place.lat, place.lng).copy(auto = it) }

    /** A point with a name (the phone's own location); six decimals, as the web app rounds. */
    fun here(name: String, lat: Double, lng: Double): PlacePick = copy(spot = Spot(name, round6(lat), round6(lng), radius), favourite = null)

    /**
     * What lies under the pin of the map (`pinSpot`): [pin], when the map was pushed there. A map that only shows the
     * place in hand changes nothing: its middle is a few metres off, and the place keeps exactly where it is. Without a
     * place in hand the map gives one only when it is asked for ([asked]: "Use this place"), and never where it still
     * stands after "Another place" ([left]).
     *
     * @param unnamed what a place without a name is called ("Pinned place").
     */
    fun under(pin: MapPin, unnamed: String, asked: Boolean = false): PlacePick {
        val lat = round6(pin.lat)
        val lng = round6(pin.lng)
        if (left != null && spot == null && PlaceRules.near(left.lat, left.lng, lat, lng)) return this
        if (!pin.moved && (spot != null || !asked)) return this
        if (spot != null && spot.lat == lat && spot.lng == lng) return this
        return copy(spot = Spot(auto.ifBlank { unnamed }, lat, lng, radius), favourite = null)
    }

    /** Can "Another place" take the place in hand? Not without one, and a task has at most [PlaceRules.MAX_PLACES]. */
    val full: Boolean get() = others.size + 1 >= PlaceRules.MAX_PLACES

    /** "Another place" (`addAnother`): the place in hand goes to the others; the next one is chosen after it. */
    fun addAnother(): PlacePick {
        val now = current ?: return this
        if (full) return this
        return copy(spot = null, others = others + now, favourite = null, auto = "", left = Point(now.lat, now.lng))
    }

    /** A tap on one of the others (`swapIn`): it comes in hand, and what was in hand takes its place. */
    fun swapIn(index: Int): PlacePick {
        val p = others.getOrNull(index) ?: return this
        val now = current
        val rest = if (now != null) others.toMutableList().also { it[index] = now } else others.filterIndexed { i, _ -> i != index }
        return copy(spot = p, radius = p.radius, radiusChosen = true, others = rest, favourite = null, auto = p.name, left = null)
    }

    /** Takes one of the others away. */
    fun remove(index: Int): PlacePick = copy(others = others.filterIndexed { i, _ -> i != index })

    /** The favourite that is exactly the place in hand: it then shows as chosen (`refreshPlaces`). */
    fun matching(saved: List<SavedPlace>): PlacePick {
        if (favourite != null || spot == null) return this
        val match = saved.firstOrNull { it.name == spot.name && it.lat == spot.lat && it.lng == spot.lng && it.radius == radius } ?: return this
        return copy(favourite = match.id)
    }

    /** What "Use this place" gives (`use`): the place in hand first, then the others; null when there is none. */
    fun result(): TaskPlace? {
        val all = listOfNotNull(current) + others
        return if (all.isEmpty()) null else TaskPlace(all, exit)
    }

    /** How many places the phone would have to watch with this choice (`drawOthers`); [watched] are those of other tasks. */
    fun total(watched: Int): Int = watched + others.size + if (spot != null) 1 else 0

    /** As text, to keep across a rotation and a stopped process. */
    fun encode(): String = buildJsonObject {
        spot?.let { put("spot", json(it)) }
        put("exit", exit)
        put("radius", radius)
        put("chosen", radiusChosen)
        put("others", buildJsonArray { for (o in others) add(json(o)) })
        favourite?.let { put("fav", it) }
        if (auto.isNotEmpty()) put("auto", auto)
        left?.let {
            put("leftLat", it.lat)
            put("leftLng", it.lng)
        }
    }.toString()

    companion object {
        /**
         * The chooser as it opens for a task with [place] (or without one). A radius outside what the slider has
         * (an older task) comes within it, as the web app's slider does.
         */
        fun open(place: TaskPlace?): PlacePick =
            if (place == null) PlacePick()
            else PlacePick(spot = place.first, exit = place.exit, radius = PlaceRules.clampRadius(place.first.radius.toDouble()), radiusChosen = true, others = place.spots.drop(1), auto = place.first.name)

        /** A favourite that is being changed ([place]), or a new one: it is not chosen from anywhere. */
        fun manage(place: SavedPlace?): PlacePick =
            if (place == null) PlacePick() else PlacePick(spot = place.spot, radius = PlaceRules.clampRadius(place.radius.toDouble()), radiusChosen = true, auto = place.name)

        fun decode(text: String): PlacePick = try {
            val o = TickJson.parseToJsonElement(text) as JsonObject
            PlacePick(
                spot = o.child("spot")?.let(::spot),
                exit = o.flag("exit") == true,
                radius = (o.number("radius") ?: PlaceRules.RADIUS_ENTER.toDouble()).roundToInt(),
                radiusChosen = o.flag("chosen") == true,
                others = (o["others"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::spot) },
                favourite = o.text("fav"),
                auto = o.text("auto").orEmpty(),
                left = o.number("leftLat")?.let { lat -> o.number("leftLng")?.let { Point(lat, it) } },
            )
        } catch (_: Exception) {
            PlacePick()
        }

        private fun round6(x: Double): Double = Math.round(x * 1e6) / 1e6

        private fun json(s: Spot) = buildJsonObject {
            put("name", s.name)
            put("lat", s.lat)
            put("lng", s.lng)
            put("radius", JsonPrimitive(s.radius))
        }

        private fun spot(o: JsonObject): Spot? {
            return Spot(o.text("name").orEmpty(), o.number("lat") ?: return null, o.number("lng") ?: return null, (o.number("radius") ?: return null).roundToInt())
        }
    }
}
