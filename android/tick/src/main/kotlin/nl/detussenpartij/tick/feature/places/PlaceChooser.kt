package nl.detussenpartij.tick.feature.places

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.covered
import nl.detussenpartij.tick.core.places.Found
import nl.detussenpartij.tick.core.places.GeoSearch
import nl.detussenpartij.tick.core.places.PlaceMap
import nl.detussenpartij.tick.core.places.PlaceMapRequest
import nl.detussenpartij.tick.core.places.PlacePick
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.SavedPlace
import nl.detussenpartij.tick.core.places.SavedPlaces
import nl.detussenpartij.tick.core.places.TaskPlace
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import nl.detussenpartij.tick.core.taskedit.rememberErrand

/** What the search of the chooser shows under its field. */
internal sealed interface SearchView {
    /** Nothing typed (or one letter): no list. */
    data object Idle : SearchView
    data object Searching : SearchView

    /** At most five addresses; an empty list says "Nothing found". */
    data class Results(val places: List<Found>) : SearchView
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
private val PickSaver = Saver<PlacePick, String>(save = { it.encode() }, restore = { PlacePick.decode(it) })

/** How long after the last key the search starts. */
internal const val SEARCH_DELAY_MS = 450L

/**
 * The place chooser of a task: what public/map.js is in the web app, without the map. Your favourites and the places
 * you used last come first (they need no connection), then an address through the server's search, the phone's own
 * location, and the map when the app has one ([PlaceMap]). Under it: on arrival or on leaving, the radius, saving
 * the place as a favourite, and more places for the same task ("Also at").
 *
 * [onUse] gets the choice ("Use this place"); the caller closes the chooser. Draw it over the screen
 * (`TimelineOverlay`).
 *
 * @param current the place the task has now.
 * @param taskId the task that is being changed, so its own places are not counted twice in what the phone watches.
 */
@Composable
internal fun PlaceChooser(current: TaskPlace?, taskId: String?, onUse: (TaskPlace?) -> Unit, onDismiss: () -> Unit) {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picked = rememberSaveable(stateSaver = PickSaver) { mutableStateOf(PlacePick.open(current)) }
    var pick by picked
    var query by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var search by remember { mutableStateOf<SearchView>(SearchView.Idle) }
    var locating by remember { mutableStateOf(false) }
    val noticed = remember { mutableStateOf<String?>(null) }
    var notice by noticed
    val named = rememberSaveable(stateSaver = NullableText) { mutableStateOf<TextFieldValue?>(null) }
    var naming by named
    val edited = rememberSaveable { mutableStateOf<String?>(null) }
    var editing by edited
    // Why renaming or deleting the favourite that is being edited did not work.
    val editFailed = remember { mutableStateOf<String?>(null) }
    val errand = rememberErrand("favourite") { ChooserStates(picked, noticed, named, edited, editFailed) }
    var mapOpen by rememberSaveable { mutableStateOf(false) }

    val saved by repo.places.saved.collectAsState(emptyList())
    val tasks by repo.openTasks.collectAsState(emptyList())
    val recent = remember(tasks, saved) { PlaceRules.recent(tasks, saved.map { it.name }) }
    val watched = remember(tasks, taskId) { PlaceRules.watched(tasks, taskId) }

    // The favourites the phone has are shown at once; the server's list follows when there is a connection.
    LaunchedEffect(Unit) { repo.places.load() }
    // A place that is exactly a favourite shows that favourite as chosen.
    LaunchedEffect(saved) { pick = pick.matching(saved) }

    val typed = query.text.trim()
    LaunchedEffect(typed) {
        if (typed.length < SavedPlaces.MIN_QUERY) {
            search = SearchView.Idle
            return@LaunchedEffect
        }
        delay(SEARCH_DELAY_MS)
        search = SearchView.Searching
        search = when (val res = repo.places.search(typed)) {
            is GeoSearch.Results -> SearchView.Results(res.places)
            GeoSearch.Offline -> SearchView.Offline
            is GeoSearch.Failed -> SearchView.Failed(res.message)
        }
    }

    val words = Words(context)
    fun said(res: Online): String? = when (res) {
        is Online.Ok -> null
        Online.Offline -> words(R.string.map_online_only)
        is Online.Refused -> if (res.key == "err.place_exists") words(R.string.map_favorite_exists) else res.message?.takeIf { it.isNotBlank() } ?: words(R.string.map_something_wrong)
    }

    fun locate() {
        if (locating) return
        locating = true
        notice = null
        scope.launch {
            val at = try {
                PlaceHere.locate(context)
            } catch (_: SecurityException) {
                null
            }
            locating = false
            if (at == null) {
                notice = words(R.string.nat_quick_place_no_location)
            } else {
                val time = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.getDefault()).format(ZonedDateTime.now())
                pick = pick.here(context.getString(R.string.nat_quick_place_here_name, time), at.lat, at.lng)
            }
        }
    }
    // "My location" without the permission: the app's explanation, the phone's question, and then the location.
    var wantsHere by rememberSaveable { mutableStateOf(false) }
    val ask = rememberPlacesAsk(settings = false) {
        if (wantsHere && context.mayLocate()) {
            wantsHere = false
            locate()
        }
    }

    PlaceChooserContent(
        pick = pick,
        query = query,
        search = search,
        saved = saved,
        recent = recent,
        locating = locating,
        notice = notice,
        naming = naming,
        watched = watched,
        hasMap = PlaceMap.screen != null,
        modifier = Modifier.covered(mapOpen || saved.any { it.id == editing }),
        on = object : PlaceChooserEvents {
            override fun query(value: TextFieldValue) {
                query = value
            }

            override fun found(place: Found) {
                pick = pick.found(place)
                query = TextFieldValue("")
                notice = null
            }

            override fun here() {
                if (context.mayLocate()) locate() else {
                    wantsHere = true
                    ask.start()
                }
            }

            override fun map() {
                mapOpen = true
            }

            override fun favourite(place: SavedPlace) {
                pick = pick.favourite(place)
                notice = null
            }

            override fun editFavourite(place: SavedPlace) {
                editFailed.value = null
                editing = place.id
            }

            override fun recent(place: TaskPlace) {
                pick = pick.recent(place)
                notice = null
            }

            override fun trigger(exit: Boolean) {
                pick = pick.trigger(exit)
            }

            override fun radius(metres: Float) {
                pick = pick.radius(metres.toDouble())
            }

            override fun naming(value: TextFieldValue?) {
                naming = value
                notice = null
            }

            override fun startNaming() {
                // The name of the favourite it came from, else the name of the place (`openFavRow`).
                val name = saved.firstOrNull { it.id == pick.favourite }?.name ?: pick.spot?.name.orEmpty()
                naming = TextFieldValue(name, TextRange(0, name.length))
                notice = null
            }

            override fun saveFavourite() {
                val name = naming?.text?.trim().orEmpty()
                val spot = pick.current ?: return
                if (name.isEmpty()) {
                    notice = words(R.string.map_name_needed)
                    return
                }
                errand.run({
                    val res = repo.places.save(spot.copy(name = name))
                    res to if (res is Online.Ok) repo.places.saved.first().firstOrNull { it.name == name } else null
                }) { (res, made), here, shown ->
                    val why = said(res)
                    here.notice.value = why
                    if (why != null) {
                        if (!shown) context.toast(why)
                    } else {
                        here.naming.value = null
                        // The new favourite is the place in hand now (`refreshPlaces(n)`).
                        here.pick.value = here.pick.value.copy(spot = spot.copy(name = name), favourite = made?.id)
                    }
                }
            }

            override fun addAnother() {
                notice = if (pick.full) context.getString(R.string.map_max_places, PlaceRules.MAX_PLACES.toString()) else words(R.string.nat_place_added)
                pick = pick.addAnother()
            }

            override fun swapIn(index: Int) {
                pick = pick.swapIn(index)
            }

            override fun remove(index: Int) {
                pick = pick.remove(index)
            }

            override fun use() = onUse(pick.result())

            override fun dismiss() = onDismiss()
        },
    )

    fun edit(work: suspend () -> Online, then: (ChooserStates) -> Unit = {}) = errand.run(work) { res, here, shown ->
        val why = said(res)
        here.editFailed.value = why
        if (why == null) {
            then(here)
            here.editing.value = null
        } else if (!shown) {
            context.toast(why)
        }
    }

    saved.firstOrNull { it.id == editing }?.let { place ->
        EditFavourite(
            place = place,
            failure = editFailed,
            busy = errand.busy,
            onRename = { name -> edit({ repo.places.rename(place.id, name) }) },
            onDelete = { edit({ repo.places.delete(place.id) }) { here -> if (here.pick.value.favourite == place.id) here.pick.value = here.pick.value.copy(favourite = null) } },
            onClose = { editing = null },
        )
    }

    if (mapOpen) {
        PlaceMap.screen?.invoke(PlaceMapRequest(pick.current, pick.exit, pick.others)) { spot ->
            mapOpen = false
            if (spot != null) pick = pick.fromMap(spot)
        }
    }
}

/** What an answer of the server changes in the chooser: see [PlaceChooser]. */
private class ChooserStates(
    val pick: MutableState<PlacePick>,
    val notice: MutableState<String?>,
    val naming: MutableState<TextFieldValue?>,
    val editing: MutableState<String?>,
    val editFailed: MutableState<String?>,
)

private fun Context.toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()

/** A text of the app, by its id. */
private class Words(private val context: Context) {
    operator fun invoke(id: Int): String = context.getString(id)
}

private val NullableText = Saver<TextFieldValue?, String>(save = { it?.text ?: NO_TEXT }, restore = { if (it == NO_TEXT) null else TextFieldValue(it, TextRange(it.length)) })
private const val NO_TEXT = "\u0000"

private fun Context.mayLocate(): Boolean = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

/**
 * "Rename or delete" of a favourite (`editPlace` in map.js asks for a new name and deletes on an empty one; here the
 * two are buttons). Tasks that use the place keep their copy. The dialog stays open with the reason when the server
 * says no.
 */
@Composable
private fun EditFavourite(place: SavedPlace, failure: MutableState<String?>, busy: Boolean, onRename: (String) -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    var name by rememberSaveable(place.id, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(place.name, TextRange(place.name.length))) }
    var deleting by rememberSaveable(place.id) { mutableStateOf(false) }
    var failed by failure
    val nameNeeded = stringResource(R.string.map_name_needed)

    if (deleting) {
        TickDialogInScreen(
            onDismiss = onClose,
            title = stringResource(R.string.map_confirm_delete, place.name),
            text = failed ?: stringResource(R.string.map_delete_note),
        ) {
            DialogButton(stringResource(R.string.map_delete), kind = ButtonKind.Danger, enabled = !busy, onClick = onDelete)
            DialogButton(stringResource(R.string.map_cancel), kind = ButtonKind.Ghost, onClick = onClose)
        }
        return
    }
    TickDialogInScreen(onDismiss = onClose, title = stringResource(R.string.map_edit_favorite_label, place.name), text = failed) {
        val save = {
            val typed = name.text.trim()
            when {
                typed.isEmpty() -> failed = nameNeeded
                typed == place.name -> onClose()
                else -> onRename(typed)
            }
        }
        TickField(name, { name = it }, label = stringResource(R.string.map_favorite_name), maxLength = 100, onDone = save)
        DialogButton(stringResource(R.string.map_save), enabled = !busy, onClick = save)
        DialogButton(stringResource(R.string.map_delete), kind = ButtonKind.Danger, enabled = !busy) {
            failed = null
            deleting = true
        }
        DialogButton(stringResource(R.string.map_cancel), kind = ButtonKind.Ghost, onClick = onClose)
    }
}
