package nl.detussenpartij.tick.feature.quickadd

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.SwitchRow

/**
 * "Keep Quick add open": after a task was added the window stays, empty, for the next one. The same choice as the
 * checkbox "Add another one after this" in the window itself; only on this phone.
 */
@Composable
internal fun QuickAddSettings() {
    val context = LocalContext.current
    var keepOpen by remember { mutableStateOf(LegacyWidget.keepOpen(context)) }
    // Back from the window: its own checkbox may have changed the choice.
    LifecycleResumeEffect(Unit) {
        keepOpen = LegacyWidget.keepOpen(context)
        onPauseOrDispose {}
    }
    SwitchRow(stringResource(R.string.nat_quick_stay), keepOpen, stringResource(R.string.nat_quick_stay_note)) {
        LegacyWidget.setKeepOpen(context, it)
        keepOpen = it
    }
}
