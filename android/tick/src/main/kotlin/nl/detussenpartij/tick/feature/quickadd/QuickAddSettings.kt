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
import nl.detussenpartij.tick.core.design.InfoLine
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.SettingSpot
import nl.detussenpartij.tick.core.design.SwitchRow

/**
 * Quick add's page in Settings: what it is, the choice "Add another one after this" (the same one as the checkbox
 * in the window itself) and a button that opens the window.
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
    QuickAddSettingsContent(
        keepOpen = keepOpen,
        onKeepOpen = {
            LegacyWidget.setKeepOpen(context, it)
            keepOpen = it
        },
        onOpen = { LegacyWidget.openQuickAdd(context) },
    )
}

/** The page without its wiring. */
@Composable
internal fun QuickAddSettingsContent(keepOpen: Boolean, onKeepOpen: (Boolean) -> Unit, onOpen: () -> Unit) {
    RowGroup {
        SettingSpot(QuickAddFeature.KEEP_OPEN) { SwitchRow(stringResource(R.string.nat_quick_keep_open), keepOpen, onChange = onKeepOpen) }
        OpenRow(stringResource(R.string.nat_quick_open), action = true, onClick = onOpen)
    }
    InfoLine(stringResource(R.string.nat_quick_help))
}
