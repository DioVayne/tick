package nl.detussenpartij.tick.feature.quickadd

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * Quick add: the small window for a new task that opens without the app, from the plus of the widget, from the app
 * icon's shortcut "New task" and from "Share" in another app (a text or a link becomes the task). The work is the
 * code of the old app (`src/main/java`: QuickAddActivity, QuickAddPlan, SharedText); the task goes to the data layer.
 *
 * Switched off (Settings → Features) the share sheet no longer lists Tick and the shortcut "New task" is gone
 * (`LegacyWidget.quickAdd`); the plus of a widget then opens the app on that widget's list.
 */
object QuickAddFeature : Feature {
    override val id = "quickadd"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_quick_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_quickadd) }

    override val settingsSection = SettingsSection(
        id = "quickadd",
        title = { stringResource(R.string.nat_quick_title) },
        order = 42,
        group = SettingsGroup.Use,
        icon = TickIcons.Plus,
        subtitle = { stringResource(R.string.nat_line_quickadd) },
        content = { QuickAddSettings() },
    )

    override fun start(ctx: FeatureContext) = LegacyWidget.startQuickAdd()

    override fun stop() = LegacyWidget.stopQuickAdd()

    // The shortcuts under the app icon ("New task") carry a text of the app: they are set again in the new language.
    override fun onLanguageChanged() = LegacyWidget.startQuickAdd()
}
