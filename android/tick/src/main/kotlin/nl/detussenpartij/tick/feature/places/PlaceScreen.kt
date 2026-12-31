package nl.detussenpartij.tick.feature.places

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.places.Found
import nl.detussenpartij.tick.core.places.GeoSearch
import nl.detussenpartij.tick.core.places.MapAccess
import nl.detussenpartij.tick.core.places.PlaceMap
import nl.detussenpartij.tick.core.places.PlaceMapControl
import nl.detussenpartij.tick.core.places.PlaceMapPhase
import nl.detussenpartij.tick.core.places.PlaceMapRequest
import nl.detussenpartij.tick.core.places.PlacePick
import nl.detussenpartij.tick.core.places.SavedPlaces
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.web.rememberRelogin
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.resume
import nl.detussenpartij.tick.why

/** What the search shows under its field. */
internal sealed interface SearchView {
    /** Nothing asked: no list. */
    data object Idle : SearchView
    data object Searching : SearchView

    /** At most five addresses for [query]; an empty list says "Nothing found". */
    data class Results(val query: String, val places: List<Found>) : SearchView
    data object Offline : SearchView

    /** The server's own words, when it gave them. */
    data class Failed(val message: String?) : SearchView
}

/** A point on earth; what "My location" gives. */
internal data class LatLng(val lat: Double, val lng: Double)

/** Where "My location" gets the phone's location from; a test puts its own in. */
internal object PlaceHere {
    @Volatile var locate: suspend (Context) -> LatLng? = ::fusedLocation
}

/** Keeps a [PlacePick] across a rotation and a stopped process. */
internal val PickSaver = Saver<PlacePick, String>(save = { it.encode() }, restore = { PlacePick.decode(it) })

/** How often the screen asks the map where its pin is. */
internal const val LOOK_MS = 400L

/**
 * What the two screens with a map share, the chooser of a task ([PlaceChooser]) and the one that makes or changes a
 * favourite in Settings ([PlaceEditor]): the search, "My location" and the map, and how the place in hand ([pick]) and
 * the pin of the map follow each other.
 *
 * The place in hand is what counts and what is kept. The map is told where to stand ([aim]), and is asked now and then
 * whether the user pushed it away ([look]); so nothing depends on a map being there.
 */
@Stable
internal class PlaceDesk(val pick: MutableState<PlacePick>, val query: MutableState<TextFieldValue>, private val unnamed: String) {
    var search by mutableStateOf<SearchView>(SearchView.Idle)
    var locating by mutableStateOf(false)
    var notice by mutableStateOf<String?>(null)

    /** The map on the screen; null while the app has none. */
    var control by mutableStateOf<PlaceMapControl?>(null)

    /** Goes up to try the map again. */
    var attempt by mutableIntStateOf(0)

    val mapShown: Boolean get() = control?.phase == PlaceMapPhase.SHOWN

    // Goes up each time the app itself moves the map: an answer about the pin from before that is no use any more.
    private var aimed = 0

    /** Puts [spot] under the pin. */
    fun aim(spot: Spot?) {
        aimed++
        if (spot != null) control?.driver?.show(spot.lat, spot.lng)
    }

    /** Puts a point under the pin without choosing it: the map opens where the phone is. */
    fun aimAt(at: LatLng) {
        aimed++
        control?.driver?.show(at.lat, at.lng)
    }

    /** Takes over where the pin is, when the user pushed the map there; or in any case, when it is [asked] for. */
    suspend fun look(asked: Boolean = false) {
        val before = aimed
        val pin = control?.driver?.pin() ?: return
        if (before == aimed) pick.value = pick.value.under(pin, unnamed, asked)
    }

    /** A place chosen from a list, a search or the phone's location: in hand and under the pin. */
    fun choose(next: PlacePick) {
        pick.value = next
        notice = null
        aim(next.spot)
    }
}

@Composable
internal fun rememberPlaceDesk(open: () -> PlacePick): PlaceDesk {
    val pick = rememberSaveable(stateSaver = PickSaver) { mutableStateOf(open()) }
    val query = rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val unnamed = stringResource(R.string.map_pinned_place)
    return remember(pick, query, unnamed) { PlaceDesk(pick, query, unnamed) }
}

/** What the user does with the search, the map and the phone's location; the same on both screens. */
@Stable
internal class PlaceActions(val find: () -> Unit, val here: () -> Unit)

/**
 * Keeps the map of [desk] and the place in hand together, and gives the search and "My location".
 */
@Composable
internal fun rememberPlaceActions(desk: PlaceDesk): PlaceActions {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    if (desk.mapShown) {
        val pick = desk.pick.value
        LaunchedEffect(desk.control) {
            // The map opens at the place in hand; without one it opens where the phone is, when the app may know that.
            // That only moves the map: nobody chose anything yet.
            desk.aim(pick.spot)
            if (pick.spot == null && pick.left == null && context.mayLocate()) launch {
                val at = locate(context) ?: return@launch
                val pin = desk.control?.driver?.pin()
                if (desk.pick.value.spot == null && pin?.moved != true) desk.aimAt(at)
            }
            while (true) {
                delay(LOOK_MS)
                desk.look()
            }
        }
        LaunchedEffect(desk.control, pick.radius) { desk.control?.driver?.radius(pick.radius) }
        LaunchedEffect(desk.control, pick.others) { desk.control?.driver?.others(pick.others) }
    }

    fun findHere() {
        if (desk.locating) return
        desk.locating = true
        desk.notice = null
        scope.launch {
            val at = locate(context)
            desk.locating = false
            if (at == null) {
                desk.notice = context.getString(R.string.nat_quick_place_no_location)
            } else {
                val time = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.getDefault()).format(ZonedDateTime.now())
                desk.choose(desk.pick.value.here(context.getString(R.string.nat_quick_place_here_name, time), at.lat, at.lng))
            }
        }
    }
    // "My location" without the permission: the app's explanation, the phone's question, and then the location.
    var wantsHere by rememberSaveable { mutableStateOf(false) }
    val ask = rememberPlacesAsk(settings = false) {
        if (wantsHere && context.mayLocate()) {
            wantsHere = false
            findHere()
        }
    }

    return PlaceActions(
        find = {
            val typed = desk.query.value.text.trim()
            if (typed.length >= SavedPlaces.MIN_QUERY && desk.search != SearchView.Searching) {
                keyboard?.hide()
                desk.search = SearchView.Searching
                scope.launch {
                    val res = repo.places.search(typed)
                    // Emptied meanwhile: nobody is waiting for it any more.
                    if (desk.search != SearchView.Searching) return@launch
                    desk.search = when (res) {
                        is GeoSearch.Results -> SearchView.Results(typed, res.places)
                        GeoSearch.Offline -> SearchView.Offline
                        is GeoSearch.Failed -> SearchView.Failed(context.why(res.error))
                    }
                }
            }
        },
        here = {
            if (context.mayLocate()) findHere() else {
                wantsHere = true
                ask.start()
            }
        },
    )
}

/** Draws the map of [desk], when the app has one, and tells [desk] about it; or says why there is none. */
@Composable
internal fun rememberDeskMap(desk: PlaceDesk): MapPart {
    val login = rememberRelogin()
    val draw = PlaceMap.screen
    if (draw == null) {
        LaunchedEffect(Unit) { desk.control = null }
        return missingMap(login)
    }
    val control = remember(desk, desk.attempt, draw) {
        val pick = desk.pick.value
        PlaceMapControl(PlaceMapRequest(pick.current, pick.exit, pick.others))
    }
    LaunchedEffect(control) { desk.control = control }
    return when (control.phase) {
        PlaceMapPhase.OFFLINE -> MapPart.Gone(offline = true) { desk.attempt++ }
        PlaceMapPhase.NEEDS_LOGIN -> MapPart.Login(login)
        PlaceMapPhase.FAILED -> MapPart.Gone(offline = false) { desk.attempt++ }
        else -> MapPart.Shown(control, draw)
    }
}

/** Why there is no map to draw ([MapAccess]). [login]: "Log in again". */
@Composable
private fun missingMap(login: () -> Unit): MapPart {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val access by remember(repo) { repo.mapAccess }.collectAsStateWithLifecycle(null)
    val offline by remember(repo) { repo.syncState.map { it.offline }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
    // Right after logging in the map is on its way; when it does not come, that is said.
    var late by remember(access) { mutableStateOf(false) }
    LaunchedEffect(access) {
        delay(MAP_LATE_MS)
        late = true
    }
    val retry: () -> Unit = { scope.launch { repo.refresh() } }
    return when (access) {
        MapAccess.NEEDS_LOGIN -> MapPart.Login(login)
        MapAccess.NEVER -> MapPart.Never
        MapAccess.YES -> if (late) MapPart.Gone(offline = false, retry) else MapPart.None
        MapAccess.UNKNOWN -> if (offline) MapPart.Gone(offline = true, retry) else MapPart.None
        null -> MapPart.None
    }
}

/** How long a map that should be there may take to come. */
private const val MAP_LATE_MS = 1_500L

/** Closing with the phone's own back, first what is open over the map: the list of the search. */
@Composable
internal fun PlaceBack(desk: PlaceDesk, onDismiss: () -> Unit) {
    BackHandler { if (desk.search != SearchView.Idle) desk.search = SearchView.Idle else onDismiss() }
}

/** Why a change of the favourites did not work, in words; null when it did. */
internal fun Context.whyNot(res: Online): String? = when (res) {
    is Online.Ok -> null
    Online.Offline -> getString(R.string.map_online_only)
    is Online.Refused -> if (res.key == "err.place_exists") getString(R.string.map_favorite_exists) else why(res.error) ?: getString(R.string.map_something_wrong)
}

internal fun Context.mayLocate(): Boolean = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

private suspend fun locate(context: Context): LatLng? = try {
    PlaceHere.locate(context)
} catch (_: SecurityException) {
    null
}

/**
 * Where the phone is now, as the old app's Quick add asks it (`useCurrentLocation`): one fresh, precise location.
 * Null when the phone gives none (location off, no fix). The caller has checked the permission.
 */
@SuppressLint("MissingPermission")
internal suspend fun fusedLocation(context: Context): LatLng? = suspendCancellableCoroutine { cont ->
    try {
        LocationServices.getFusedLocationProviderClient(context.applicationContext)
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { loc -> if (cont.isActive) cont.resume(loc?.let { LatLng(it.latitude, it.longitude) }) }
            .addOnFailureListener { if (cont.isActive) cont.resume(null) }
    } catch (_: RuntimeException) {
        if (cont.isActive) cont.resume(null)
    }
}
