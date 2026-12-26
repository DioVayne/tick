package nl.detussenpartij.tick.feature.places

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyLocation.PlacesState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.StatusLine
import nl.detussenpartij.tick.core.design.TickTheme

/**
 * Place alerts in Settings: whether they work, and while something is still needed what that is and the button that
 * asks for it step by step ([PlacesFlow]); and how late arrival notifications came. The log has a page of its own
 * ([PlacesLog]).
 */
@Composable
internal fun PlacesSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(LegacyLocation.permissions(context)) }

    fun reload() {
        scope.launch { state = LegacyLocation.placesState(context) }
    }

    // Back on the screen (also from the phone's settings): look again, and set the places when that is possible now.
    LifecycleResumeEffect(Unit) {
        LegacyLocation.resumed(context)
        reload()
        onPauseOrDispose {}
    }

    // The questions, step by step, with their explanations (PlacesAsk.kt; a task that gets a place asks the same).
    val ask = rememberPlacesAsk(onChanged = ::reload)

    PlacesSettingsContent(state, onEnable = ask.start)
}

/** The block without its wiring: drawn from [state] alone, so a test or a screenshot can show every state. */
@Composable
internal fun PlacesSettingsContent(state: PlacesState, onEnable: () -> Unit) {
    val context: Context = LocalContext.current
    val missing = PlacesFlow.missing(context, state)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        StatusLine(
            ok = missing == null,
            title = stringResource(if (missing == null) R.string.nat_loc_on else R.string.nat_loc_off),
            note = missing ?: stringResource(R.string.nat_line_places),
        )
        if (missing != null) BlockButton(stringResource(R.string.nat_loc_button), onEnable)
        PlacesFlow.skipped(context, state)?.let { BlockText(it) }
        PlacesFlow.stats(context, state)?.let { BlockText(it, quiet = true) }
    }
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
    PlacesLogContent(log) { LegacyLocation.copyLog(context) }
}

/** The page without its wiring. */
@Composable
internal fun PlacesLogContent(log: String, onCopy: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        BlockText(stringResource(R.string.nat_geolog_help), quiet = true)
        BlockButton(stringResource(R.string.nat_geolog_copy), onCopy)
        BlockText(log)
    }
}
