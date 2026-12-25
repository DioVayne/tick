package nl.detussenpartij.tick.feature.widget

import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.SettingsSection

/**
 * The home-screen widget: the tasks of a list (or Today, or everything) with a circle to tick them, Undo, a plus and
 * a refresh button. The work is the code of the old app, copied as it was (`src/main/java`: TaskWidgetProvider,
 * TaskListService, WidgetRows, WidgetClickActivity, SettingsActivity for one widget's settings, …); its tasks come
 * from the data layer through [LegacyWidget] and `LegacyTasks`.
 *
 * Switched off (Settings → Features) the widgets on the home screen show one quiet line that says so, their alarm is
 * gone and nothing refreshes them; the widget itself stays in the launcher's list (Android decides that from the
 * manifest), so switching it on again brings every widget back as it was.
 */
object WidgetFeature : Feature {
    override val id = "widget"

    init {
        // In every start of the process, also one the widget itself started: the widgets are drawn again after a sync.
        LegacyWidget.install()
    }

    override val settingsSection = SettingsSection(
        id = "widget",
        title = { stringResource(R.string.nat_widget_settings) },
        order = 50,
        content = { WidgetSettings() },
    )

    override fun start(ctx: FeatureContext) = LegacyWidget.start()

    override fun stop() = LegacyWidget.stop()
}
