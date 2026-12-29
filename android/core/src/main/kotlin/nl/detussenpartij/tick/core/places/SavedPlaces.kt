package nl.detussenpartij.tick.core.places

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.calendar.OnlineCall
import nl.detussenpartij.tick.core.data.KeptAnswer
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.logic.TextCut
import java.net.URLEncoder
import kotlin.math.roundToInt

/** How a search for an address ended. */
sealed interface GeoSearch {
    /** The server answered; [places] may be empty ("Nothing found"). At most five. */
    data class Results(val places: List<Found>) : GeoSearch

    /** No connection (`map.search_offline`). */
    data object Offline : GeoSearch

    /** The server said no or failed: [error] is why (`err.geocode_busy`, `err.geocode_failed`). */
    data class Failed(val error: ServerError) : GeoSearch
}

/**
 * The favourite places and the address search of the feature `places`: the calls of public/places.js. The favourites
 * are kept on the phone (the server's last answer), so the chooser shows them at once and without a connection, as
 * `loadPlaces` does with its local copy. Changing them and searching need the server right now; nothing is queued.
 * Get it with `TickRepository.places`.
 */
class SavedPlaces internal constructor(store: LocalStore, private val online: OnlineCall) {
    private val kept = KeptAnswer(store, KEY)

    /** The favourites in the server's order (by name), as the phone last saw them. */
    val saved: Flow<List<SavedPlace>> = kept.flow.map(::parse).distinctUntilChanged()

    /** How many favourites there are; null while the server never said on this phone. */
    val count: Flow<Int?> = kept.flow.map { answer -> answer?.let { parse(it).size } }.distinctUntilChanged()

    /** Fetches the favourites again (`GET /api/places`); a failure leaves what the phone had. */
    suspend fun load(): Online = online("GET", "/api/places", null) { res ->
        res.array?.let { kept.keep(this, it) }
        res.array?.size ?: 0
    }

    /** A new favourite (`savePlace`). A name that exists is refused with `err.place_exists`. */
    suspend fun save(spot: Spot): Online = thenLoad("POST", "/api/places", body(spot))

    private fun body(spot: Spot) = buildJsonObject {
        put("name", spot.name)
        put("lat", spot.lat)
        put("lng", spot.lng)
        put("radius", spot.radius)
    }

    /** Another name for a favourite (`renamePlace`). Tasks that use the place keep their copy. */
    suspend fun rename(id: String, name: String): Online =
        thenLoad("PATCH", "/api/places/" + enc(id), buildJsonObject { put("name", name) })

    /** Another name, point and radius for a favourite (`updatePlace`), from the place itself on the map. */
    suspend fun update(id: String, spot: Spot): Online = thenLoad("PATCH", "/api/places/" + enc(id), body(spot))

    /** Removes a favourite (`deletePlace`). */
    suspend fun delete(id: String): Online = thenLoad("DELETE", "/api/places/" + enc(id), null) { mark ->
        // Gone on the phone at once, also when fetching the list again fails.
        kept.change(mark) { before -> (before as? JsonArray)?.let { arr -> JsonArray(arr.filter { (it as? JsonObject)?.text("id") != id }) } }
    }

    // A change of the favourites, and then the list again, both for the login that asked.
    private suspend fun thenLoad(method: String, path: String, body: JsonObject?, first: suspend (SessionMark) -> Unit = {}): Online = online.work { mark ->
        online(method, path, body) { 1 }.also {
            if (it is Online.Ok) {
                first(mark)
                load()
            }
        }
    }

    /**
     * Searches an address through the Tick server (`geocode`: `GET /api/geocode`, the server asks OpenStreetMap, so
     * the phone never talks to it). [query] must be 2 to 200 characters; shorter gives no results without asking.
     */
    suspend fun search(query: String): GeoSearch {
        val q = query.trim()
        if (q.length < MIN_QUERY) return GeoSearch.Results(emptyList())
        var found: List<Found> = emptyList()
        val res = online("GET", "/api/geocode?q=" + enc(TextCut.to(q, MAX_QUERY)), null) { answer ->
            found = answer.array.orEmpty().mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                Found(o.text("name") ?: return@mapNotNull null, o.number("lat") ?: return@mapNotNull null, o.number("lng") ?: return@mapNotNull null)
            }
            found.size
        }
        return when (res) {
            is Online.Ok -> GeoSearch.Results(found)
            Online.Offline -> GeoSearch.Offline
            is Online.Refused -> GeoSearch.Failed(res.error)
        }
    }

    companion object {
        /** The named value of the store the favourites are kept under. */
        const val KEY = "places"
        const val MIN_QUERY = 2
        const val MAX_QUERY = 200

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        internal fun parse(answer: JsonElement?): List<SavedPlace> = (answer as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            SavedPlace(
                id = o.text("id") ?: return@mapNotNull null,
                name = o.text("name").orEmpty(),
                lat = o.number("lat") ?: return@mapNotNull null,
                lng = o.number("lng") ?: return@mapNotNull null,
                radius = (o.number("radius") ?: PlaceRules.RADIUS_ENTER.toDouble()).roundToInt(),
            )
        }
    }
}
