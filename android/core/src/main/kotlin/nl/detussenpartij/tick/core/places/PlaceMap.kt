package nl.detussenpartij.tick.core.places

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/**
 * What the map is opened with.
 *
 * @property spot the place in hand (centre the map on it, with its radius), or null: start where the map likes.
 * @property exit the circle is for leaving.
 * @property others the other places of the task, to draw as quiet circles.
 */
class PlaceMapRequest(val spot: Spot?, val exit: Boolean, val others: List<Spot>)

/** What the map of a [PlaceMapControl] is doing. */
enum class PlaceMapPhase {
    /** On its way: there is nothing to see yet. */
    LOADING,

    /** The map is on the screen and does what the app asks. */
    SHOWN,

    /** No connection: a map needs one. */
    OFFLINE,

    /** It could not be opened for another reason. */
    FAILED,
}

/**
 * What lies under the pin of the map now.
 *
 * @property moved the user pushed the map since the app last put it somewhere ([PlaceMapDriver.show]).
 */
data class MapPin(val lat: Double, val lng: Double, val moved: Boolean)

/** What the map does for the app while it is [PlaceMapPhase.SHOWN]. */
interface PlaceMapDriver {
    /** Puts the point under the pin. */
    fun show(lat: Double, lng: Double)

    /** The circle around the pin, in metres. */
    fun radius(metres: Int)

    /** The quiet circles of the other places. */
    fun others(places: List<Spot>)

    /** Where the pin is now; null when the map does not say (in time). */
    suspend fun pin(): MapPin?
}

/**
 * A map on the screen, between the screen that uses it and the one that draws it ([PlaceMap.screen]). The first follows
 * [phase] and asks through [driver]; the second sets both.
 */
class PlaceMapControl(val start: PlaceMapRequest) {
    var phase by mutableStateOf(PlaceMapPhase.LOADING)

    /** Only while the map is [PlaceMapPhase.SHOWN]. */
    var driver: PlaceMapDriver? = null
}

/**
 * THE hook for the map of the screens that pick a place. The native app draws no map itself; whoever has one (the web
 * app's map page in a web view) sets [screen] once, at the start of the app. While it is null those screens have the
 * places that are known, the address search and the phone's own location.
 *
 * [screen] is drawn in the room the screen has for it and holds the map alone, with a pin that stands still in the
 * middle: everything around it (the search, the favourites, the radius, the buttons) is the app's own.
 */
object PlaceMap {
    var screen: (@Composable (map: PlaceMapControl, modifier: Modifier) -> Unit)? by mutableStateOf(null)
}
