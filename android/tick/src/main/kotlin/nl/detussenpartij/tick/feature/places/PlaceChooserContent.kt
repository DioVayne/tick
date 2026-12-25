package nl.detussenpartij.tick.feature.places

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.suspendCancellableCoroutine
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.places.Found
import nl.detussenpartij.tick.core.places.PlacePick
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.SavedPlace
import nl.detussenpartij.tick.core.places.TaskPlace
import nl.detussenpartij.tick.core.taskedit.StepColors
import kotlin.coroutines.resume

/** What the user does in the chooser. */
internal interface PlaceChooserEvents {
    fun query(value: TextFieldValue)
    fun found(place: Found)
    fun here()
    fun map()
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
 * @param hasMap the app has a map ([nl.detussenpartij.tick.core.places.PlaceMap]): offer "Pick on the map".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaceChooserContent(
    pick: PlacePick,
    query: TextFieldValue,
    search: SearchView,
    saved: List<SavedPlace>,
    recent: List<TaskPlace>,
    locating: Boolean,
    notice: String?,
    naming: TextFieldValue?,
    watched: Int,
    hasMap: Boolean,
    on: PlaceChooserEvents,
    modifier: Modifier = Modifier,
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val texts = PlaceTexts.remember()
    val title = stringResource(R.string.map_choose_place)
    PickerFrame(title = title, onDismiss = on::dismiss, modifier = modifier, hideKeyboard = false) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = type.heading, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.semantics { heading() })

            // ---------- where ----------
            TickField(
                value = query,
                onValueChange = on::query,
                label = stringResource(R.string.map_search_label),
                hint = stringResource(R.string.map_search_placeholder),
                maxLength = 200,
                action = ImeAction.Search,
            )
            SearchList(search, query.text.trim(), on::found)

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(
                    label = stringResource(if (locating) R.string.nat_quick_place_locating else R.string.map_my_location),
                    icon = TickIcons.Place,
                    enabled = !locating,
                    onClick = on::here,
                )
                if (hasMap) Chip(label = stringResource(R.string.nat_place_map), icon = TickIcons.Search, onClick = on::map)
            }

            Label(stringResource(R.string.map_favorites))
            if (saved.isEmpty()) {
                Text(stringResource(R.string.map_no_favorites), style = type.meta, color = colors.muted)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (place in saved) {
                        Chip(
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
            if (recent.isNotEmpty()) {
                Label(stringResource(R.string.nat_place_recent))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (place in recent) {
                        val spot = pick.spot
                        Chip(
                            label = place.first.name,
                            selected = pick.favourite == null && spot != null && spot.name == place.first.name && spot.lat == place.first.lat && spot.lng == place.first.lng,
                            onClick = { on.recent(place) },
                        )
                    }
                }
            }

            // ---------- the place in hand ----------
            val spot = pick.current
            if (spot != null) {
                Row(
                    Modifier.fillMaxWidth().clip(TickTheme.shapes.control).background(StepColors.place.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(TickIcons.Place, contentDescription = null, tint = StepColors.place, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        spot.name,
                        style = type.body,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    Text(texts.radius(spot.radius), style = type.meta, color = colors.muted)
                }
            }

            Label(stringResource(R.string.map_when))
            Row(Modifier.fillMaxWidth().clip(TickTheme.shapes.control).background(colors.fill).padding(3.dp).selectableGroup()) {
                Segment(stringResource(R.string.map_on_arrive), !pick.exit, Modifier.weight(1f)) { on.trigger(false) }
                Segment(stringResource(R.string.map_on_leave), pick.exit, Modifier.weight(1f)) { on.trigger(true) }
            }
            Text(stringResource(if (pick.exit) R.string.map_when_exit_note else R.string.map_when_enter_note), style = type.meta, color = colors.muted)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(stringResource(R.string.map_radius), Modifier.weight(1f))
                Text(texts.radius(pick.radius), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.text)
            }
            val radiusName = stringResource(R.string.map_radius)
            val radiusNow = texts.radius(pick.radius)
            Slider(
                value = pick.radius.toFloat(),
                onValueChange = on::radius,
                valueRange = PlaceRules.RADIUS_MIN.toFloat()..PlaceRules.RADIUS_MAX.toFloat(),
                steps = (PlaceRules.RADIUS_MAX - PlaceRules.RADIUS_MIN) / PlaceRules.RADIUS_STEP - 1,
                colors = SliderDefaults.colors(
                    thumbColor = colors.accent,
                    activeTrackColor = colors.accent,
                    inactiveTrackColor = colors.line,
                    activeTickColor = colors.accent,
                    inactiveTickColor = colors.line,
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                    contentDescription = radiusName
                    stateDescription = radiusNow
                },
            )
            Text(stringResource(if (pick.exit) R.string.map_radius_exit_hint else R.string.map_radius_enter_hint), style = type.meta, color = colors.muted)

            // ---------- favourite, more places ----------
            if (spot != null) {
                if (naming == null) {
                    if (pick.favourite == null) Chip(label = stringResource(R.string.map_save_favorite), onClick = on::startNaming)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TickField(
                            value = naming,
                            onValueChange = { on.naming(it) },
                            label = stringResource(R.string.map_favorite_name),
                            maxLength = 100,
                            focus = true,
                            onDone = on::saveFavourite,
                            modifier = Modifier.weight(1f),
                        )
                        DialogButton(stringResource(R.string.map_save), Modifier.widthIn(min = 88.dp).width(104.dp), onClick = on::saveFavourite)
                    }
                }
            }
            if (pick.others.isNotEmpty()) {
                Label(stringResource(R.string.map_also_at))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    pick.others.forEachIndexed { i, other ->
                        Chip(
                            label = other.name,
                            onClick = { on.swapIn(i) },
                            end = TickIcons.Close,
                            endLabel = stringResource(R.string.map_remove_place_label, other.name),
                            onEnd = { on.remove(i) },
                        )
                    }
                }
                Text(stringResource(if (pick.exit) R.string.map_multi_note_exit else R.string.map_multi_note_enter), style = type.meta, color = colors.muted)
            }
            if (spot != null) Chip(label = stringResource(R.string.map_add_place), onClick = on::addAnother)

            val total = pick.total(watched)
            if (total > PlaceRules.PHONE_MAX) {
                Text(stringResource(R.string.map_limit_note, total.toString(), PlaceRules.PHONE_MAX.toString()), style = type.meta, color = colors.danger)
            }
            if (notice != null) {
                Text(notice, style = type.label, color = colors.text, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
            }

            DialogButton(
                label = stringResource(if (pick.others.isNotEmpty()) R.string.map_use_places else R.string.map_use_place),
                enabled = pick.result() != null,
                onClick = on::use,
            )
            DialogButton(stringResource(R.string.map_cancel), kind = ButtonKind.Ghost, onClick = on::dismiss)
        }
    }
}

/** What the search found, or why there is no list: calm sentences, never an empty hole. */
@Composable
private fun SearchList(search: SearchView, typed: String, onFound: (Found) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    @Composable
    fun Say(text: String, bad: Boolean = false) {
        Text(text, style = type.label, color = if (bad) colors.danger else colors.muted, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
    }
    when (search) {
        SearchView.Idle -> Unit
        SearchView.Searching -> Say(stringResource(R.string.nat_quick_place_searching))
        // No connection is nobody's mistake: said calmly. Red is for what the server refused.
        SearchView.Offline -> Say(stringResource(R.string.map_search_offline))
        is SearchView.Failed -> Say(search.message?.takeIf { it.isNotBlank() } ?: stringResource(R.string.map_something_wrong), bad = true)
        is SearchView.Results -> if (search.places.isEmpty()) {
            Say(stringResource(R.string.nat_quick_place_nothing_found, typed))
        } else {
            Column(Modifier.fillMaxWidth().clip(TickTheme.shapes.control).border(1.dp, colors.line, TickTheme.shapes.control)) {
                search.places.forEachIndexed { i, place ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onFound(place) }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(PlaceRules.shortName(place.name), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(place.name, style = type.small, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** A small heading above a part of the chooser. */
@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Text(text, style = TickTheme.type.meta, fontWeight = FontWeight.SemiBold, color = TickTheme.colors.muted, modifier = modifier.padding(top = 4.dp).semantics { heading() })
}

/**
 * A place to tap (`.fav` in style.css): a favourite, a recent place, "My location". [selected] marks the one in
 * hand. With [onEnd] it has a second, small button at its end (rename, remove).
 */
@Composable
private fun Chip(
    label: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    end: ImageVector? = null,
    endLabel: String? = null,
    onEnd: (() -> Unit)? = null,
) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.pill
    val ink = if (selected) colors.accent else colors.text
    Row(
        Modifier
            .clip(shape)
            .background(if (selected) colors.sel else colors.fill)
            .border(1.dp, if (selected) colors.accent else colors.line, shape)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f, fill = false)
                .selectable(selected = selected, enabled = enabled, role = Role.Button, onClick = onClick)
                .heightIn(min = 48.dp)
                .padding(start = 14.dp, end = if (onEnd != null) 6.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = if (enabled) ink else colors.muted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(label, style = TickTheme.type.label, fontWeight = FontWeight.Medium, color = if (enabled) ink else colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onEnd != null && end != null) {
            Box(
                Modifier.size(48.dp).clip(shape).clickable(role = Role.Button, onClick = onEnd).semantics { if (endLabel != null) contentDescription = endLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(end, contentDescription = null, tint = colors.muted, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** One half of "On arrival / On leaving"; the chosen one is filled, as a choice in Settings and in the web app. */
@Composable
private fun Segment(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(
        modifier
            .clip(TickTheme.shapes.small)
            .background(if (selected) colors.accent else colors.fill)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TickTheme.type.label, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) colors.accentText else colors.text, maxLines = 2)
    }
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
