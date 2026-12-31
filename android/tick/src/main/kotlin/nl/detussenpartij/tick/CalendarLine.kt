package nl.detussenpartij.tick

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.calendar.Calendars
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.tasklist.LocalClock

/**
 * "2 calendars", for the row "Calendars" on the start screen of Settings: said by both features
 * that have calendars (`phonecal` and `webpages`), so it is there when either is on. It counts what the server last
 * said, kept on the phone, and asks again when that is old. One that is there twice counts once, as far as is known
 * without reading the phone's calendar ([PhoneCalLinks.known]). Until the server ever said, the calendars that are ticked
 * on this phone. [SettingsLine.Unknown] while nothing is known: better than "no calendars yet" that is not true.
 */
@Composable
internal fun calendarLine(): SettingsLine {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val clock = LocalClock.current
    val state by repo.calendars.state.collectAsStateWithLifecycle(null)
    val at = state?.at
    val asked = state != null
    LaunchedEffect(asked) {
        if (asked && (at == null || clock() - at > Calendars.STALE_MS)) {
            // Only that says where they come from, and so which ones are there twice: asked when it was never said.
            repo.calendars.refresh(renew = repo.calendars.linked.first().list == null)
        }
    }
    val changes by PhoneCalLinks.changes.collectAsStateWithLifecycle()
    val extra by produceState<Int?>(null, state, changes) { value = if (state == null) null else PhoneCalLinks.known(context, repo, clock()).extra }
    val ticked = remember(state) { LegacyPhone.tickedCalendars(context) }
    val n = linkedCalendars(state, ticked, extra) ?: return SettingsLine.Unknown
    return SettingsLine.Says(when (n) {
        0 -> stringResource(R.string.nat_now_cal_none)
        1 -> stringResource(R.string.nat_now_cal_one)
        else -> stringResource(R.string.nat_now_cal_many, n.toString())
    })
}

/**
 * How many calendars are in Tick, as far as the phone knows: see [calendarLine].
 *
 * @param extra so many of them are there for the second time; null while that is being looked up.
 */
internal fun linkedCalendars(state: CalendarState?, ticked: Int, extra: Int?): Int? = when {
    state == null -> null
    state.loaded && state.calendars < 2 -> state.calendars
    state.loaded -> extra?.let { (state.calendars - it).coerceAtLeast(1) }
    else -> ticked.takeIf { it > 0 }
}
