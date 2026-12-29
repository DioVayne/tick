package nl.detussenpartij.tick.feature.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.SettingsLine

/**
 * The widget's block in Settings: what it is (and how to put one on the home screen), how many there are, and the
 * button to the settings of a widget (which list it shows, Compact or Roomy, text size and line spacing): the screen
 * of the old app, which also opens from the widget itself (long-press → settings).
 */
@Composable
internal fun WidgetSettings() {
    val context = LocalContext.current
    WidgetSettingsContent(widgetCount()) { LegacyWidget.openSettings(context) }
}

/** How many widgets there are, looked at again on the way back from the home screen: one may have been added or removed. */
@Composable
private fun widgetCount(): Int {
    val context = LocalContext.current
    var count by remember { mutableIntStateOf(LegacyWidget.count(context)) }
    LifecycleResumeEffect(Unit) {
        count = LegacyWidget.count(context)
        onPauseOrDispose {}
    }
    return count
}

/** "1 on your home screen", for the start screen of Settings. */
@Composable
internal fun widgetLine(): SettingsLine {
    val count = widgetCount()
    return SettingsLine.Says(if (count == 0) stringResource(R.string.nat_now_widget_none) else stringResource(R.string.nat_now_widget_count, count.toString()))
}

/** The block without its wiring: drawn from [count] alone. */
@Composable
internal fun WidgetSettingsContent(count: Int, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        BlockText(stringResource(R.string.nat_widget_help), quiet = true)
        if (count > 0) {
            BlockText(stringResource(if (count == 1) R.string.nat_widget_count_one else R.string.nat_widget_count_many, count.toString()))
            BlockButton(stringResource(R.string.nat_widget_settings), onOpen)
        }
    }
}
