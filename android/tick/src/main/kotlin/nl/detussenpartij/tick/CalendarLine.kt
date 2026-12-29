package nl.detussenpartij.tick

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.calendar.Calendars
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.tasklist.LocalClock

/**
 * "2 linked", for the row "Calendars" on the start screen of Settings: said by both features
 * that link calendars (`phonecal` and `webpages`), so it is there when either is on. It counts what the server last
 * said, kept on the phone, and asks again when that is old; until the server ever said, the calendars that are ticked
 * on this phone. [SettingsLine.Unknown] while nothing is known: better than "none linked" that is not true.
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
        if (asked && (at == null || clock() - at > Calendars.STALE_MS)) repo.calendars.refresh(renew = false)
    }
    val ticked = remember(state) { LegacyPhone.tickedCalendars(context) }
    val n = linkedCalendars(state, ticked) ?: return SettingsLine.Unknown
    return SettingsLine.Says(when (n) {
        0 -> stringResource(R.string.nat_now_cal_none)
        1 -> stringResource(R.string.nat_now_cal_one)
        else -> stringResource(R.string.nat_now_cal_many, n.toString())
    })
}

/** How many calendars are linked, as far as the phone knows: see [calendarLine]. */
internal fun linkedCalendars(state: CalendarState?, ticked: Int): Int? = when {
    state == null -> null
    state.loaded -> state.calendars
    else -> ticked.takeIf { it > 0 }
}
