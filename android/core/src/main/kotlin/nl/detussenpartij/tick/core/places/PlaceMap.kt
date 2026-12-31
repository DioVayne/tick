package nl.detussenpartij.tick.core.places

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text

/**
 * What the map is opened with.
 *
 * @property spot the place in hand (centre the map on it, with its radius), or null: start where the map likes.
 * @property exit the circle is for leaving.
 * @property others the other places of the task, to draw as quiet circles.
 */
class PlaceMapRequest(val spot: Spot?, val exit: Boolean, val others: List<Spot>)

/**
 * The map without a login (`GET /app-map`): a page of the Tick with only a map, that needs nothing of an account. A Tick
 * that has it says so in `GET /api/hello` (`openMap`); an older one says nothing there, and has none. The phone keeps the
 * last answer with the data of the login (`Meta.OPEN_MAP`), so it belongs to that Tick and counts without a connection.
 */
object OpenMap {
    /** Where the Tick says it. */
    const val ASK = "/api/hello"

    /** What the answer to [ASK] says; null when it is no answer of a Tick, so nothing is known. */
    fun said(answer: ApiResult?): Boolean? = (answer as? ApiResult.Ok)?.obj?.takeIf { it.text("app") == "tick" }?.let { it.flag("openMap") == true }

    /** [said] as it is kept. */
    fun keep(there: Boolean): String = if (there) "1" else "0"

    /** Does what is kept say there is one? Not known yet is no. */
    fun kept(value: String?): Boolean = value == "1"
}

/**
 * Is there a map for who is logged in, and if not, why? `TickRepository.mapAccess` says it, and nothing else decides it: the
 * page with the map follows it, the screens without one say what it says, and so does the question to log in once more.
 */
enum class MapAccess {
    /** Yes. Without a connection it still does not come ([PlaceMapPhase.OFFLINE]). */
    YES,

    /**
     * The only map of this Tick is a page behind its login ([OpenMap] is not there), and this login cannot open those
     * (`Account.opensWebPages`): logging in again helps.
     */
    NEEDS_LOGIN,

    /** This Tick opens no pages for the app: logging in again would not help. */
    NEVER,

    /** The Tick has not said yet what it can. */
    UNKNOWN;

    companion object {
        /** What the server says when it opens its pages for the app (`GET /api/config`). */
        const val SERVER_FLAG = "webLogin"

        /**
         * [app]: the login can open pages; [offered] what the server says of [SERVER_FLAG], null until it answered;
         * [open]: this Tick has the map without a login ([OpenMap]), and then none of the other two matters.
         */
        fun of(app: Boolean, offered: Boolean?, open: Boolean): MapAccess = when {
            open -> YES
            offered == null -> UNKNOWN
            !offered -> NEVER
            app -> YES
            else -> NEEDS_LOGIN
        }
    }
}

/** What the map of a [PlaceMapControl] is doing. */
enum class PlaceMapPhase {
    /** On its way: there is nothing to see yet. */
    LOADING,

    /** The map is on the screen and does what the app asks. */
    SHOWN,

    /** No connection: a map needs one. */
    OFFLINE,

    /** The server does not let this login open it. */
    NEEDS_LOGIN,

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
 * app's map page in a web view) sets [screen], and takes it away when it cannot be there ([MapAccess]). While it is null those
 * screens say so and have the places that are known, the address search and the phone's own location.
 *
 * [screen] is drawn in the room the screen has for it and holds the map alone, with a pin that stands still in the
 * middle: everything around it (the search, the favourites, the radius, the buttons) is the app's own.
 */
object PlaceMap {
    var screen: (@Composable (map: PlaceMapControl, modifier: Modifier) -> Unit)? by mutableStateOf(null)
}
