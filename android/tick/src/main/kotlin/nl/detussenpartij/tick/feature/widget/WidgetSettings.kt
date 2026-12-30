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
import nl.detussenpartij.tick.core.design.FactRow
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
    WidgetSettingsContent(widgetCount(), canAdd = remember(context) { LegacyWidget.canAdd(context) }, onAdd = { LegacyWidget.add(context) }) { LegacyWidget.openSettings(context) }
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

/** The foot of the page: how to add the widget, by hand when the button above did not do it. */
@Composable
internal fun widgetInfo(): String {
    val context = LocalContext.current
    val button = widgetCount() == 0 && remember(context) { LegacyWidget.canAdd(context) }
    return stringResource(if (button) R.string.nat_widget_foot else R.string.nat_info_widget)
}

/**
 * The row without its wiring: drawn from [count] alone. Without a widget there is nothing to set: then it adds one, or where
 * the home screen cannot do that ([canAdd]) it only says that there is none and the foot of the page tells how.
 */
@Composable
internal fun WidgetSettingsContent(count: Int, canAdd: Boolean = true, onAdd: () -> Unit = {}, onOpen: () -> Unit) {
    val none = stringResource(R.string.nat_now_widget_none)
    when {
        count > 0 -> OpenRow(stringResource(R.string.nat_widget_settings), stringResource(R.string.nat_now_widget_count, count.toString()), onClick = onOpen)
        canAdd -> OpenRow(stringResource(R.string.nat_widget_add), none, action = true, onClick = onAdd)
        else -> FactRow(none)
    }
}
