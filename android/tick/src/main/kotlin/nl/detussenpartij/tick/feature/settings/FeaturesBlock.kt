package nl.detussenpartij.tick.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.withCompositionLocals
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.design.RowCard
import nl.detussenpartij.tick.core.design.RowDivider
import nl.detussenpartij.tick.core.design.SettingSpot
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.Feature

/**
 * Features: a switch for every part of Tick the user may turn off, each with a real name (`Feature.name`), one line
 * that says what it does (`Feature.about`) and, while it is on and the phone does not allow something it needs, a
 * line that says what (`Feature.needsLine`). Only what can be switched here and now is listed: a feature the build left
 * out or the server does not offer is not shown.
 */
@Composable
internal fun FeaturesBlock() {
    val features = LocalFeatures.current ?: return
    val enabled by features.enabledFlow.collectAsState()
    val switchable = remember(enabled) { FeatureOrder.sort(features.switchable()) }
    Text(stringResource(R.string.nat_features_note), style = TickTheme.type.meta, color = TickTheme.colors.muted, modifier = Modifier.padding(horizontal = TickTheme.spacing.tight))
    RowCard {
        switchable.forEachIndexed { at, feature ->
            if (at > 0) RowDivider()
            SettingSpot(SettingsBlocks.featureArg(feature.id)) {
                FeatureSwitch(feature, on = feature in enabled, onChange = { features.context.user.set(feature.id, it) })
            }
        }
    }
}

/**
 * The features the user switched off here, for the search: each with its own name and the words of the settings it
 * would bring, so a new feature is found without being named anywhere. What the build left out or the server does not
 * offer is not among them.
 */
@Composable
internal fun switchedOff(): List<SwitchedOff> {
    val features = LocalFeatures.current ?: return emptyList()
    val enabled by features.enabledFlow.collectAsState()
    val server by features.serverFlow.collectAsState()
    val off = remember(enabled, server) { FeatureOrder.sort(features.switchable() - enabled.toSet()) }
    val context = LocalContext.current
    val languages = remember(context, LocalConfiguration.current) { SettingsSearch.languages(context) }
    return off.map { feature ->
        key(feature.id) {
            val names = languages.map { inIt -> withCompositionLocals(LocalContext provides inIt, LocalConfiguration provides inIt.resources.configuration) { featureName(feature) } }
            val words = remember(feature, server) { feature.settings(server).flatMap { s -> listOf(s.title, s.words) + s.finds.flatMap { listOf(it.name, it.words) } }.distinct() }
            SwitchedOff(feature.id, featureName(feature), names, words)
        }
    }
}

/**
 * The order of the switches: the way a person looks for them, not the order the app starts them in. First the
 * screens (Today, the Calendar, Tidy up), then notifications, then doing things together, then what stands outside
 * the app (the widget, Quick add and what belongs to it), what AI does, and last the app itself. A feature that is not named here
 * comes after these, in the order of the app's feature list: add its id when you add a switchable feature.
 */
internal object FeatureOrder {
    val ids = listOf(
        "today", "calendar", "manager",
        "reminders", "places", "drive",
        "share", "sharedlists", "attachments", "celebrate", "background",
        "widget", "quickadd", "agendapick", "phonecal", "voice",
        "makesmaller", "aiduration", "aimanager",
        "updates",
    )

    fun sort(features: List<Feature>): List<Feature> = features.sortedBy { f -> ids.indexOf(f.id).let { if (it < 0) ids.size else it } }
}

/** The name of a feature at its switch. Every feature of the app has its own; the rest is for a feature without one. */
@Composable
internal fun featureName(feature: Feature): String = feature.name?.invoke()
    ?: remember(feature) { feature.destinations().firstOrNull() }?.label?.invoke()
    ?: feature.id

@Composable
private fun FeatureSwitch(feature: Feature, on: Boolean, onChange: (Boolean) -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    val needs = if (on) feature.needsLine?.invoke() else null
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp)
            .padding(horizontal = 14.dp, vertical = sp.pad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(sp.block),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(sp.hair)) {
            Text(featureName(feature), style = TickTheme.type.body, fontWeight = FontWeight.Medium, color = colors.text)
            feature.about?.let { Text(it(), style = TickTheme.type.meta, color = colors.muted) }
            if (needs != null) Text(needs, style = TickTheme.type.meta, color = colors.bell)
        }
        Switch(checked = on, onCheckedChange = null)
    }
}
