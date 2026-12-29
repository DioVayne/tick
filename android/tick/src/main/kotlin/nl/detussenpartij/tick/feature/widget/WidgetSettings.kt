package nl.detussenpartij.tick.feature.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.feature.SettingsLine

/**
 * The widget's row in Settings: how many there are, and the way to the settings of a widget (which list it shows,
 * Compact or Roomy, text size and line spacing): the screen of the old app, which also opens from the widget itself
 * (long-press → settings).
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

/** The row without its wiring: drawn from [count] alone. Without a widget there is nothing to set, and the foot of the page says how to add one. */
@Composable
internal fun WidgetSettingsContent(count: Int, onOpen: () -> Unit) {
    val state = if (count == 0) stringResource(R.string.nat_now_widget_none) else stringResource(R.string.nat_now_widget_count, count.toString())
    OpenRow(stringResource(R.string.nat_widget_settings), state, enabled = count > 0, onClick = onOpen)
}
