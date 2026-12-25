package nl.detussenpartij.tick.feature.placecheck

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyLocation.PlaceCheckResult
import nl.detussenpartij.tick.LegacyLocation.PlaceCheckState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme

/** How the last test went, in words. */
internal fun placeCheckStatus(context: Context, s: PlaceCheckState): String = when (s.result) {
    PlaceCheckResult.NONE -> context.getString(R.string.nat_placecheck_status_none)
    PlaceCheckResult.WAITING -> context.getString(R.string.nat_placecheck_status_waiting)
    PlaceCheckResult.BLOCKED -> context.getString(R.string.nat_placecheck_status_blocked)
    PlaceCheckResult.MISSING -> context.getString(R.string.nat_placecheck_status_missing)
    PlaceCheckResult.ARRIVED -> {
        // Up to five seconds late counts as on time.
        val whenText = if (s.lateSeconds <= 5) context.getString(R.string.nat_placecheck_on_time)
        else context.getString(R.string.nat_placecheck_late, s.lateSeconds.toString())
        context.getString(if (s.locked) R.string.nat_placecheck_status_arrived_locked else R.string.nat_placecheck_status_arrived_unlocked, whenText)
    }
}

/** The block of the test notification in Settings: what it is, the button and how the last test went. */
@Composable
internal fun PlaceCheckSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<PlaceCheckState?>(null) }

    fun reload() {
        scope.launch { state = LegacyLocation.placeCheckState(context) }
    }

    // Back on the screen (after the test, with the phone unlocked again): look how it went.
    LifecycleResumeEffect(Unit) {
        reload()
        onPauseOrDispose {}
    }
    // While a test is waiting and the screen stays on: look again until it has an outcome.
    LaunchedEffect(state?.result) {
        while (state?.result == PlaceCheckResult.WAITING) {
            delay(2_000)
            state = LegacyLocation.placeCheckState(context)
        }
    }

    val now = state ?: return
    PlaceCheckSettingsContent(now) {
        LegacyLocation.schedulePlaceCheck(context)
        reload()
    }
}

/** The block without its wiring: drawn from [state] alone. */
@Composable
internal fun PlaceCheckSettingsContent(state: PlaceCheckState, onTest: () -> Unit) {
    val context: Context = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        BlockText(stringResource(R.string.nat_placecheck_help), quiet = true)
        BlockButton(stringResource(R.string.nat_placecheck_button), onTest)
        BlockText(placeCheckStatus(context, state), live = true)
    }
}
