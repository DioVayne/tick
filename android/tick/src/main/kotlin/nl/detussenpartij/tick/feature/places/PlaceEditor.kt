package nl.detussenpartij.tick.feature.places

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.BoxButton
import nl.detussenpartij.tick.core.design.BoxKind
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.covered
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.places.Found
import nl.detussenpartij.tick.core.places.PlacePick
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.SavedPlace
import nl.detussenpartij.tick.core.taskedit.rememberErrand

/**
 * The favourite places in Settings (`renderPlaces` in public/settingsview.js): each with its radius and "Change", and
 * a button for a new one. Both open the map ([PlaceEditor]).
 *
 * @param change false: only the list. The map is a screen of the feature, which is not there while the person has the
 *   notifications at places switched off.
 */
@Composable
internal fun PlaceList(change: Boolean) {
    val repo = LocalRepository.current
    val nav = LocalNavigator.current
    val colors = TickTheme.colors
    val type = TickTheme.type
    val texts = PlaceTexts.remember()
    val saved by repo.places.saved.collectAsState(null)
    var offline by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { offline = repo.places.load() == Online.Offline }

    val places = saved ?: return
    Column(Modifier.fillMaxWidth()) {
        if (places.isEmpty()) Text(stringResource(if (change) R.string.set_no_places else R.string.nat_now_no_places), style = type.label, color = colors.muted, modifier = Modifier.padding(vertical = 8.dp))
        for (place in places) {
            Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Text(place.name, style = type.body, color = colors.text)
                Text(texts.radius(place.radius), style = type.meta, color = colors.muted)
                val edit = stringResource(R.string.set_place_edit)
                if (change) BoxButton(edit, { nav.open(PlacesFeature.EDIT, place.id) }, says = "$edit, ${place.name}")
            }
            Box(Modifier.fillMaxWidth().padding(top = 6.dp).height(1.dp).background(colors.line))
        }
        if (offline) Text(stringResource(R.string.set_online_only), style = type.meta, color = colors.muted, modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
        if (change) BoxButton(stringResource(R.string.set_place_add), { nav.open(PlacesFeature.EDIT, null) }, Modifier.padding(top = 6.dp), kind = BoxKind.Tint)
    }
}

/**
 * Makes a new favourite or changes the one with [id] (`managePlace` in public/map.js): the map, a name and the radius,
 * and Save, Delete and Cancel. It needs the server; when that says no, the screen stays open with the reason and with
 * everything that was typed.
 */
@Composable
internal fun PlaceEditor(id: String?) {
    val repo = LocalRepository.current
    val close = rememberClose()
    val saved by repo.places.saved.collectAsState(null)
    // The one that was opened, kept while it is being changed: after Delete it is gone from the list.
    var opened by remember { mutableStateOf<SavedPlace?>(null) }
    val list = saved ?: return
    if (opened == null && id != null) opened = list.firstOrNull { it.id == id }
    if (id != null && opened == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    PlaceEditor(opened) { close() }
}

private class EditorStates(val desk: PlaceDesk, val deleting: MutableState<Boolean>, val close: () -> Unit)

@Composable
private fun PlaceEditor(place: SavedPlace?, close: () -> Unit) {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val desk = rememberPlaceDesk { PlacePick.manage(place) }
    val map = rememberDeskMap(desk)
    val does = rememberPlaceActions(desk)
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(place?.name.orEmpty())) }
    val asked = rememberSaveable { mutableStateOf(false) }
    var deleting by asked
    val errand = rememberErrand("place.edit") { EditorStates(desk, asked, close) }
    val pick = desk.pick.value

    fun change(work: suspend () -> Online) = errand.run(work) { res, here, shown ->
        val why = context.whyNot(res)
        when {
            why == null -> here.close()
            shown -> {
                here.desk.notice = why
                here.deleting.value = false
            }
            else -> context.toast(why)
        }
    }

    fun save() {
        val typed = name.text.trim()
        if (typed.isEmpty()) {
            desk.notice = context.getString(R.string.map_name_needed)
            return
        }
        scope.launch {
            desk.look(asked = true)
            val spot = desk.pick.value.current?.copy(name = typed)
            if (spot == null) {
                desk.notice = context.getString(R.string.map_move_first)
                return@launch
            }
            change { if (place != null) repo.places.update(place.id, spot) else repo.places.save(spot) }
        }
    }

    PlaceBack(desk) { close() }
    PlaceFrame(
        title = stringResource(if (place != null) R.string.map_edit_place else R.string.map_new_place),
        map = map,
        query = desk.query.value,
        search = desk.search,
        spot = pick.current,
        locating = desk.locating,
        modifier = Modifier.covered(deleting),
        on = object : PlaceFrameEvents {
            override fun query(value: TextFieldValue) {
                desk.query.value = value
                if (value.text.isEmpty()) desk.search = SearchView.Idle
            }

            override fun find() = does.find()

            override fun found(place: Found) {
                desk.search = SearchView.Idle
                desk.query.value = TextFieldValue("")
                desk.choose(desk.pick.value.found(place))
                if (name.text.isBlank()) name = TextFieldValue(PlaceRules.shortName(place.name))
            }

            override fun here() = does.here()
        },
        foot = {
            desk.notice?.let {
                Text(it, style = TickTheme.type.label, color = TickTheme.colors.text, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
            }
            BoxButton(
                stringResource(R.string.map_save),
                ::save,
                Modifier.fillMaxWidth(),
                kind = BoxKind.Primary,
                enabled = !errand.busy && (pick.current != null || map is MapPart.Shown),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (place != null) BoxButton(stringResource(R.string.map_delete), { deleting = true }, Modifier.weight(1f), kind = BoxKind.Danger, enabled = !errand.busy)
                BoxButton(stringResource(R.string.map_cancel), { close() }, Modifier.weight(1f))
                if (place == null) Spacer(Modifier.weight(1f))
            }
        },
    ) {
        PlacePart(stringResource(R.string.map_favorite_name)) {
            TickField(
                value = name,
                onValueChange = {
                    name = it
                    desk.notice = null
                },
                label = stringResource(R.string.map_favorite_name),
                maxLength = 100,
            )
        }
        RadiusPart(pick.radius, exitHint = true) { desk.pick.value = desk.pick.value.radius(it.toDouble()) }
    }

    if (deleting && place != null) {
        DeleteFavourite(place.name, failed = null, busy = errand.busy, onDelete = { change { repo.places.delete(place.id) } }, onClose = { deleting = false })
    }
}
