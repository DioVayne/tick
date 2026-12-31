package nl.detussenpartij.tick.feature.places

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.BoxButton
import nl.detussenpartij.tick.core.design.BoxKind
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.covered
import nl.detussenpartij.tick.core.places.Found
import nl.detussenpartij.tick.core.places.PlacePick
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.SavedPlace
import nl.detussenpartij.tick.core.places.TaskPlace
import nl.detussenpartij.tick.core.taskedit.rememberErrand

/**
 * The place chooser of a task, as `pickLocation` in public/map.js: the map at once, over the whole screen, with the
 * search above it and under it your favourites, on arrival or on leaving, the radius, and the buttons "Use this
 * place", "Another place" and "Save as favourite". The places you used last stand under the favourites. Without a map
 * (no connection, a login from before the app could show one, a Tick without) it says why, and the rest does the same work.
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
    val desk = rememberPlaceDesk { PlacePick.open(current) }
    val map = rememberDeskMap(desk)
    val does = rememberPlaceActions(desk)
    var pick by desk.pick
    val named = rememberSaveable(stateSaver = NullableText) { mutableStateOf<TextFieldValue?>(null) }
    var naming by named
    val edited = rememberSaveable { mutableStateOf<String?>(null) }
    var editing by edited
    // Why renaming or deleting the favourite that is being edited did not work.
    val editFailed = remember { mutableStateOf<String?>(null) }
    val errand = rememberErrand("favourite") { ChooserStates(desk, named, edited, editFailed) }

    val saved by repo.places.saved.collectAsState(emptyList())
    val tasks by repo.openTasks.collectAsState(emptyList())
    val recent = remember(tasks, saved) { PlaceRules.recent(tasks, saved.map { it.name }) }
    val watched = remember(tasks, taskId) { PlaceRules.watched(tasks, taskId) }

    // The favourites the phone has are shown at once; the server's list follows when there is a connection.
    LaunchedEffect(Unit) { repo.places.load() }
    // A place that is exactly a favourite shows that favourite as chosen.
    LaunchedEffect(saved) { pick = pick.matching(saved) }

    PlaceBack(desk, onDismiss)
    PlaceChooserContent(
        pick = pick,
        map = map,
        query = desk.query.value,
        search = desk.search,
        saved = saved,
        recent = recent,
        locating = desk.locating,
        notice = desk.notice,
        naming = naming,
        watched = watched,
        modifier = Modifier.covered(saved.any { it.id == editing }),
        on = object : PlaceChooserEvents {
            override fun query(value: TextFieldValue) {
                desk.query.value = value
                if (value.text.isEmpty()) desk.search = SearchView.Idle
            }

            override fun find() = does.find()

            override fun found(place: Found) {
                desk.search = SearchView.Idle
                desk.query.value = TextFieldValue("")
                desk.choose(pick.found(place))
            }

            override fun here() = does.here()

            override fun favourite(place: SavedPlace) = desk.choose(pick.favourite(place))

            override fun editFavourite(place: SavedPlace) {
                editFailed.value = null
                editing = place.id
            }

            override fun recent(place: TaskPlace) = desk.choose(pick.recent(place))

            override fun trigger(exit: Boolean) {
                pick = pick.trigger(exit)
            }

            override fun radius(metres: Float) {
                pick = pick.radius(metres.toDouble())
            }

            override fun naming(value: TextFieldValue?) {
                naming = value
                desk.notice = null
            }

            override fun startNaming() {
                // The name of the favourite it came from, else the name of the place (`openFavRow`).
                val name = saved.firstOrNull { it.id == pick.favourite }?.name ?: pick.auto.ifBlank { pick.spot?.name.orEmpty() }
                naming = TextFieldValue(name, TextRange(0, name.length))
                desk.notice = null
            }

            override fun saveFavourite() {
                val name = naming?.text?.trim().orEmpty()
                if (name.isEmpty()) {
                    desk.notice = context.getString(R.string.map_name_needed)
                    return
                }
                scope.launch {
                    desk.look(asked = true)
                    val spot = pick.current ?: return@launch
                    errand.run({
                        val res = repo.places.save(spot.copy(name = name))
                        res to if (res is Online.Ok) repo.places.saved.first().firstOrNull { it.name == name } else null
                    }) { (res, made), here, shown ->
                        val why = context.whyNot(res)
                        here.desk.notice = why
                        if (why != null) {
                            if (!shown) context.toast(why)
                        } else {
                            here.naming.value = null
                            // The new favourite is the place in hand now (`refreshPlaces(n)`).
                            here.desk.pick.value = here.desk.pick.value.copy(spot = spot.copy(name = name), favourite = made?.id, auto = name)
                        }
                    }
                }
            }

            override fun addAnother() {
                scope.launch {
                    desk.look(asked = true)
                    desk.notice = when {
                        pick.spot == null -> context.getString(R.string.map_move_first)
                        pick.full -> context.getString(R.string.map_max_places, PlaceRules.MAX_PLACES.toString())
                        desk.mapShown -> context.getString(R.string.map_add_place_hint)
                        else -> context.getString(R.string.nat_place_added)
                    }
                    pick = pick.addAnother()
                }
            }

            override fun swapIn(index: Int) = desk.choose(pick.swapIn(index))

            override fun remove(index: Int) {
                pick = pick.remove(index)
            }

            override fun use() {
                scope.launch {
                    desk.look(asked = true)
                    val chosen = pick.result()
                    if (chosen != null) onUse(chosen) else desk.notice = context.getString(R.string.map_move_first)
                }
            }

            override fun dismiss() = onDismiss()
        },
    )

    fun edit(work: suspend () -> Online, then: (ChooserStates) -> Unit = {}) = errand.run(work) { res, here, shown ->
        val why = context.whyNot(res)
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
            onDelete = { edit({ repo.places.delete(place.id) }) { here -> here.desk.pick.value.let { if (it.favourite == place.id) here.desk.pick.value = it.copy(favourite = null) } } },
            onClose = { editing = null },
        )
    }
}

/** What an answer of the server changes in the chooser: see [PlaceChooser]. */
private class ChooserStates(
    val desk: PlaceDesk,
    val naming: MutableState<TextFieldValue?>,
    val editing: MutableState<String?>,
    val editFailed: MutableState<String?>,
)

internal fun Context.toast(text: String) = Tell.show(applicationContext, text)

private val NullableText = Saver<TextFieldValue?, String>(save = { it?.text ?: NO_TEXT }, restore = { if (it == NO_TEXT) null else TextFieldValue(it, TextRange(it.length)) })
private const val NO_TEXT = "\u0000"

/** What the user does in the chooser. */
internal interface PlaceChooserEvents : PlaceFrameEvents {
    fun favourite(place: SavedPlace)
    fun editFavourite(place: SavedPlace)
    fun recent(place: TaskPlace)
    fun trigger(exit: Boolean)
    fun radius(metres: Float)
    fun startNaming()
    fun naming(value: TextFieldValue?)
    fun saveFavourite()
    fun addAnother()
    fun swapIn(index: Int)
    fun remove(index: Int)
    fun use()
    fun dismiss()
}

/**
 * The chooser as it is drawn, from its state alone (so a test or a screenshot can show every state).
 *
 * @param notice one sentence about what just happened or went wrong (a favourite that exists, no location).
 * @param naming the name being typed for "Save as favourite", or null while that is closed.
 * @param watched how many places of other tasks the phone watches already.
 */
@Composable
internal fun PlaceChooserContent(
    pick: PlacePick,
    map: MapPart,
    query: TextFieldValue,
    search: SearchView,
    saved: List<SavedPlace>,
    recent: List<TaskPlace>,
    locating: Boolean,
    notice: String?,
    naming: TextFieldValue?,
    watched: Int,
    on: PlaceChooserEvents,
    modifier: Modifier = Modifier,
) {
    // The map always has a point under its pin; without a map a place has to be chosen first.
    val any = pick.current != null || map is MapPart.Shown
    PlaceFrame(
        title = stringResource(R.string.map_choose_place),
        map = map,
        query = query,
        search = search,
        spot = pick.current,
        locating = locating,
        on = on,
        modifier = modifier,
        foot = {
            if (notice != null) {
                Text(notice, style = TickTheme.type.label, color = TickTheme.colors.text, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (naming != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TickField(
                        value = naming,
                        onValueChange = { on.naming(it) },
                        label = stringResource(R.string.map_favorite_name),
                        maxLength = 100,
                        focus = true,
                        onDone = on::saveFavourite,
                        modifier = Modifier.weight(1f),
                    )
                    BoxButton(stringResource(R.string.map_save), on::saveFavourite, kind = BoxKind.Primary)
                    BoxButton("✕", { on.naming(null) }, says = stringResource(R.string.map_cancel))
                }
            }
            BoxButton(
                stringResource(if (pick.others.isNotEmpty()) R.string.map_use_places else R.string.map_use_place),
                on::use,
                Modifier.fillMaxWidth(),
                kind = BoxKind.Primary,
                enabled = any || pick.others.isNotEmpty(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BoxButton(stringResource(R.string.map_add_place), on::addAnother, Modifier.weight(1f), enabled = any)
                BoxButton(stringResource(R.string.map_save_favorite), on::startNaming, Modifier.weight(1f), enabled = any)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BoxButton(stringResource(R.string.map_close), on::dismiss, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }
        },
    ) {
        PlacePart(stringResource(R.string.map_favorites)) {
            if (saved.isEmpty()) PlaceNote(stringResource(R.string.map_no_favorites)) else PlaceChips {
                for (place in saved) {
                    PlaceChip(
                        label = place.name,
                        selected = pick.favourite == place.id,
                        onClick = { on.favourite(place) },
                        end = TickIcons.Edit,
                        endLabel = stringResource(R.string.map_edit_favorite_label, place.name),
                        onEnd = { on.editFavourite(place) },
                    )
                }
            }
        }
        PlacePart(stringResource(R.string.map_when)) {
            WhenChoice(pick.exit, on::trigger)
            PlaceNote(stringResource(if (pick.exit) R.string.map_when_exit_note else R.string.map_when_enter_note))
            if (pick.others.isNotEmpty()) PlaceNote(stringResource(if (pick.exit) R.string.map_multi_note_exit else R.string.map_multi_note_enter))
        }
        if (pick.others.isNotEmpty()) PlacePart(stringResource(R.string.map_also_at)) {
            PlaceChips {
                pick.others.forEachIndexed { i, other ->
                    PlaceChip(
                        label = other.name,
                        onClick = { on.swapIn(i) },
                        end = TickIcons.Close,
                        endLabel = stringResource(R.string.map_remove_place_label, other.name),
                        onEnd = { on.remove(i) },
                    )
                }
            }
        }
        RadiusPart(pick.radius, exitHint = pick.exit, on::radius)
        val total = pick.total(watched)
        if (total > PlaceRules.PHONE_MAX) PlaceNote(stringResource(R.string.map_limit_note, total.toString(), PlaceRules.PHONE_MAX.toString()), warn = true)
        // Under the radius: how far around the place is set for every task and stands in view at once, as in the web app.
        if (recent.isNotEmpty()) PlacePart(stringResource(R.string.nat_place_recent)) {
            PlaceChips {
                for (place in recent) {
                    val spot = pick.spot
                    PlaceChip(
                        label = place.first.name,
                        selected = pick.favourite == null && spot != null && spot.name == place.first.name && spot.lat == place.first.lat && spot.lng == place.first.lng,
                        onClick = { on.recent(place) },
                    )
                }
            }
        }
    }
}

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
        DeleteFavourite(place.name, failed, busy, onDelete, onClose)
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
        DialogButton(stringResource(R.string.map_delete), kind = ButtonKind.Danger, enabled = !busy) {
            failed = null
            deleting = true
        }
        DialogButton(stringResource(R.string.map_cancel), kind = ButtonKind.Ghost, onClick = onClose)
        DialogButton(stringResource(R.string.map_save), enabled = !busy, onClick = save)
    }
}

/** The question before a favourite is deleted; the tasks with that place keep it. */
@Composable
internal fun DeleteFavourite(name: String, failed: String?, busy: Boolean, onDelete: () -> Unit, onClose: () -> Unit) {
    TickDialogInScreen(onDismiss = onClose, title = stringResource(R.string.map_confirm_delete, name), text = failed ?: stringResource(R.string.map_delete_note)) {
        DialogButton(stringResource(R.string.map_delete), kind = ButtonKind.Danger, enabled = !busy, onClick = onDelete)
        DialogButton(stringResource(R.string.map_cancel), kind = ButtonKind.Ghost, onClick = onClose)
    }
}
