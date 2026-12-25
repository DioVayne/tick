package nl.detussenpartij.tick.feature.quickadd

import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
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

    override val settingsSection = SettingsSection(
        id = "quickadd",
        title = { stringResource(R.string.nat_quick_title) },
        order = 52,
        content = { QuickAddSettings() },
    )

    override fun start(ctx: FeatureContext) = LegacyWidget.startQuickAdd()

    override fun stop() = LegacyWidget.stopQuickAdd()
}
