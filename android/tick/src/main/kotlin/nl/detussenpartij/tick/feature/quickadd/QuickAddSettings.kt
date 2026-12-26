package nl.detussenpartij.tick.feature.quickadd

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockSwitch
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.SettingSpot
import nl.detussenpartij.tick.core.design.TickTheme

/**
 * Quick add's block in Settings: what it is, the choice "Add another one after this" (the same one as the checkbox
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

/** The block without its wiring. */
@Composable
internal fun QuickAddSettingsContent(keepOpen: Boolean, onKeepOpen: (Boolean) -> Unit, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        BlockText(stringResource(R.string.nat_quick_help), quiet = true)
        SettingSpot(QuickAddFeature.KEEP_OPEN) { BlockSwitch(stringResource(R.string.nat_quick_keep_open), keepOpen, onKeepOpen) }
        BlockButton(stringResource(R.string.nat_quick_open), onOpen)
    }
}
