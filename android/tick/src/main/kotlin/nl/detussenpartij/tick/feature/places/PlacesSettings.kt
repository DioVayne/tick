package nl.detussenpartij.tick.feature.places

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyLocation.PlacesState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.MasterAccess
import nl.detussenpartij.tick.core.feature.SettingsLine

/**
 * What the switch "Use location notifications" needs of the phone, and the questions for it step by step, each with its
 * explanation ([PlacesFlow]; a task that gets a place asks the same).
 */
@Composable
internal fun placesAccess(): MasterAccess {
    val context = LocalContext.current
    var state by remember { mutableStateOf(LegacyLocation.permissions(context)) }
    // Back on the screen (also from the phone's settings): look again, and set the places when that is possible now.
    LifecycleResumeEffect(Unit) {
        LegacyLocation.resumed(context)
        state = LegacyLocation.permissions(context)
        onPauseOrDispose {}
    }
    val ask = rememberPlacesAsk(onChanged = { state = LegacyLocation.permissions(context) })
    val (title, why) = when (PlacesFlow.next(state)) {
        PlacesStep.EXPLAIN_LOCATION -> R.string.nat_pair_loc_title to R.string.nat_pair_loc_text
        PlacesStep.EXPLAIN_BACKGROUND -> R.string.nat_loc_background_title to R.string.nat_loc_background_text
        else -> R.string.nat_loc_channel to R.string.nat_places_refused_text
    }
    return MasterAccess(PlacesFlow.missing(context, state), stringResource(title), stringResource(why), allow = ask.allow, ask = ask.start)
}

/**
 * "2 places, notifications on" (or off, when the person switched them off), for the start screen of Settings. While the
 * phone does not allow something only "2 places": the card on top of that screen says what is wrong, and "on" would be
 * a lie.
 */
@Composable
internal fun placesLine(): SettingsLine {
    val context = LocalContext.current
    val places = LocalRepository.current.places
    val count by places.count.collectAsStateWithLifecycle(null)
    // Nobody opened the list on this phone yet: ask, once.
    LaunchedEffect(places) { if (places.count.first() == null) places.load() }
    var allowed by remember { mutableStateOf(PlacesFlow.missing(context, LegacyLocation.permissions(context)) == null) }
    LifecycleResumeEffect(Unit) {
        allowed = PlacesFlow.missing(context, LegacyLocation.permissions(context)) == null
        onPauseOrDispose {}
    }
    val on = placesOn()
    val n = count ?: return SettingsLine.Unknown
    if (n == 0) return SettingsLine.Says(stringResource(R.string.nat_now_no_places))
    val many = if (n == 1) stringResource(R.string.set_places_one) else stringResource(R.string.set_places_count, n.toString())
    return SettingsLine.Says(if (!on) stringResource(R.string.nat_now_places_off, many) else if (allowed) stringResource(R.string.nat_now_places_on, many) else many)
}

/** Did the person leave the notifications at places switched on? */
@Composable
private fun placesOn(): Boolean = LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty().any { it.id == PlacesFeature.id }

/** What the phone says of the places it watches, read anew each time the screen comes back; null for the first moment. */
@Composable
private fun placesState(): PlacesState? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<PlacesState?>(null) }
    LifecycleResumeEffect(Unit) {
        scope.launch { state = LegacyLocation.placesState(context) }
        onPauseOrDispose {}
    }
    return state
}

/** Your places in Settings, and that some tasks are not watched when there are more than a phone watches. */
@Composable
internal fun PlacesBlock() {
    val context = LocalContext.current
    // Only while the notifications are on: without them nothing is watched, and that is what the switch says.
    val on = placesOn()
    if (on) placesState()?.let { PlacesFlow.skipped(context, it) }?.let { RowBox { Text(it, style = TickTheme.type.meta, color = TickTheme.colors.bell) } }
    PlaceList(change = on)
}

/** The page with the log of what Tick did with your places, and the button that copies it to send it along with a question. */
@Composable
internal fun PlacesLog() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var log by remember { mutableStateOf("") }
    LifecycleResumeEffect(Unit) {
        scope.launch { log = LegacyLocation.logText(context) }
        onPauseOrDispose {}
    }
    PlacesLogContent(log, placesState()?.let { PlacesFlow.stats(context, it) }) { LegacyLocation.copyLog(context) }
}

/** The page without its wiring. [stats]: how late the notifications came on average ([PlacesFlow.stats]). */
@Composable
internal fun PlacesLogContent(log: String, stats: String? = null, onCopy: () -> Unit) {
    RowGroup {
        stats?.let { RowBox { Text(it, style = TickTheme.type.body, color = TickTheme.colors.text) } }
        OpenRow(stringResource(R.string.nat_geolog_copy), action = true, onClick = onCopy)
    }
    // Above the log: that can be very long.
    InfoLine(stringResource(R.string.nat_info_geolog))
    RowGroup { RowBox { Text(log, style = TickTheme.type.meta, color = TickTheme.colors.text) } }
}
