package nl.detussenpartij.tick.feature.quickadd

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsFind
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsHeading
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.feature.Unsent

/**
 * Quick add: the small window for a new task that opens without the app, from the plus of the widget, from the app
 * icon's shortcut "New task" and from "Share" in another app (a text or a link becomes the task). The work is the
 * code of the old app (`src/main/java`: QuickAddActivity, QuickAddPlan, SharedText); the task goes to the data layer.
 *
 * Switched off (Settings → Features) the share sheet no longer lists Tick and the shortcut "New task" is gone
 * (`LegacyWidget.quickAdd`); the plus of a widget then opens the app on that widget's list.
 */
object QuickAddFeature : Feature, KeepsUnsent {
    override val id = "quickadd"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_quick_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_quickadd) }

    override fun settings(server: ServerConfig) = listOf(
        SettingsSection(
            id = "quickadd",
            title = R.string.nat_quick_title,
            group = SettingsGroup.Tasks,
            order = 30,
            words = R.string.nat_find_quickadd,
            heading = SettingsHeading.Adding,
            place = SettingsPlace.Page,
            subtitle = { stringResource(R.string.nat_quick_from) },
            finds = listOf(
                SettingsFind("quickadd", R.string.nat_quick_title, R.string.nat_find_quickadd),
                SettingsFind(KEEP_OPEN, R.string.nat_quick_keep_open, R.string.nat_find_keep_open),
            ),
            content = { QuickAddSettings() },
        ),
    )

    /** The task that was typed in the window and not added yet. */
    override suspend fun unsent(context: Context, repo: TickRepository): Unsent? = if (LegacyWidget.draftWaits(context)) Unsent(1, R.string.nat_unsent_typed) else null

    const val KEEP_OPEN = "quickadd.keepopen"

    override fun start(ctx: FeatureContext) = LegacyWidget.startQuickAdd()

    override fun stop() = LegacyWidget.stopQuickAdd()

    // The shortcuts under the app icon ("New task") carry a text of the app: they are set again in the new language.
    override fun onLanguageChanged() = LegacyWidget.startQuickAdd()
}
