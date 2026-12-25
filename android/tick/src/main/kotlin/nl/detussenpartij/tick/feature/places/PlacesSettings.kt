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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockFold
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyLocation.PlacesState
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme

/**
 * The block of place alerts in Settings: whether they work and what is still needed, the button that asks for it step
 * by step ([PlacesFlow]), how late arrival notifications came, and the log of what Tick did with your places.
 */
@Composable
internal fun PlacesSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(LegacyLocation.permissions(context)) }
    var logOpen by rememberSaveable { mutableStateOf(false) }
    var log by remember { mutableStateOf("") }

    fun reload() {
        scope.launch {
            state = LegacyLocation.placesState(context)
            if (logOpen) log = LegacyLocation.logText(context)
        }
    }

    // Back on the screen (also from the phone's settings): look again, and set the places when that is possible now.
    LifecycleResumeEffect(Unit) {
        LegacyLocation.resumed(context)
        reload()
        onPauseOrDispose {}
    }

    // The questions, step by step, with their explanations (PlacesAsk.kt; a task that gets a place asks the same).
    val ask = rememberPlacesAsk(onChanged = ::reload)

    PlacesSettingsContent(
        state = state,
        log = if (logOpen) log else null,
        onEnable = ask.start,
        onToggleLog = {
            logOpen = !logOpen
            reload()
        },
        onCopyLog = { LegacyLocation.copyLog(context) },
    )
}

/** The block without its wiring: drawn from [state] alone, so a test or a screenshot can show every state. */
@Composable
internal fun PlacesSettingsContent(state: PlacesState, log: String?, onEnable: () -> Unit, onToggleLog: () -> Unit, onCopyLog: () -> Unit) {
    val context: Context = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        BlockText(PlacesFlow.status(context, state), live = true)
        BlockButton(stringResource(R.string.nat_loc_button), onEnable)
        PlacesFlow.stats(context, state)?.let { BlockText(it, quiet = true) }
        BlockFold(stringResource(R.string.nat_geolog_title), open = log != null, onToggle = onToggleLog) {
            BlockText(stringResource(R.string.nat_geolog_help), quiet = true)
            BlockButton(stringResource(R.string.nat_geolog_copy), onCopyLog)
            BlockText(log.orEmpty())
        }
    }
}
