package nl.detussenpartij.tick.feature.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.ai.AiUsage
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.FactRow
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.SplitRow
import nl.detussenpartij.tick.core.design.SwitchRow
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.taskedit.rememberTickZone
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.logic.AiBudget
import nl.detussenpartij.tick.feature.aimanager.AiManagerFeature
import nl.detussenpartij.tick.feature.manager.tidyOn

/**
 * The row of a feature that uses AI, on the page "AI features": the same switch as in the list of features, so one that
 * is off on this phone can be put on again here ([SettingsSection.stays]).
 */
internal fun aiSection(id: String, title: Int, order: Int, words: Int, content: @Composable () -> Unit) =
    SettingsSection(id = id, title = title, group = SettingsGroup.Ai, order = order, words = words, stays = true, content = content)

/**
 * The switch of [feature] on the page "AI features"; it counts on this phone only.
 *
 * @param rests why it cannot work now whatever its switch says ("Works once Tidy up is on"): then it is drawn off and
 *   rests, and what was chosen is kept.
 * @param needs what the phone must allow first, while it is on; a tap on the words then asks for it ([onAllow]).
 */
@Composable
internal fun AiSwitch(feature: Feature, state: String?, rests: String? = null, needs: String? = null, onAllow: () -> Unit = {}) {
    val features = LocalFeatures.current ?: return
    val enabled by features.enabledFlow.collectAsState()
    val on = feature in enabled
    val name = feature.name?.invoke() ?: feature.id
    val change: (Boolean) -> Unit = { features.context.user.set(feature.id, it) }
    when {
        rests != null -> SwitchRow(name, false, rests, enabled = false, onChange = change)
        on && needs != null -> SplitRow(name, state, true, onOpen = onAllow, warning = needs, opens = stringResource(R.string.nat_phone_perm_allow), onChange = change)
        else -> SwitchRow(name, on, state, onChange = change)
    }
}

/** What was used of the budget of today, under the switches. */
@Composable
internal fun AiToday() {
    val help = LocalRepository.current.ai
    val usage by help.usage.collectAsState()
    var trouble by remember { mutableStateOf<Online?>(null) }
    // Asking what was used costs nothing of it.
    LaunchedEffect(help) { trouble = help.loadUsage().takeIf { it !is Online.Ok } }
    val known = usage
    Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        RowHeading(stringResource(R.string.ai_today))
        RowGroup {
            when {
                trouble == Online.Offline -> FactRow(stringResource(R.string.ai_usage_offline), live = true)
                trouble != null -> FactRow(stringResource(R.string.ai_usage_unknown), live = true)
                known == null -> FactRow(stringResource(R.string.set_loading))
                else -> RowBox { UsageBar(known) }
            }
        }
    }
}

/** "4 on" or "Off", on the start screen of Settings: how many of them work. */
@Composable
internal fun aiLine(): String {
    val features = LocalFeatures.current ?: return ""
    val enabled by features.enabledFlow.collectAsState()
    val tidy = tidyOn()
    val on = remember(enabled, tidy) { features.switchable().count { it.id in AiFeature.FLAGS && it in enabled && (it.id != AiManagerFeature.id || tidy) } }
    return if (on == 0) stringResource(R.string.nat_now_off) else stringResource(R.string.nat_ai_on, on.toString())
}

/** `usageBar`: how much of the budget is used, as a part of the day and not in tokens, and when it is full again. */
@Composable
internal fun UsageBar(usage: AiUsage) {
    val colors = TickTheme.colors
    val locale = LocalConfiguration.current.locales[0]
    val zone = rememberTickZone()
    val times = remember(zone, locale) { TaskTimes(zone, locale.language) }
    val used = AiBudget.used(usage.used, usage.budget)
    if (used == AiBudget.Used.NoLimit) {
        Text(stringResource(R.string.nat_ai_no_limit), style = TickTheme.type.label, color = colors.text)
        return
    }
    val share = AiBudget.share(usage.used, usage.budget).toFloat()
    val says = if (used is AiBudget.Used.Percent) stringResource(R.string.nat_ai_used, used.n.toString()) else stringResource(R.string.nat_ai_used_little)
    val reset = stringResource(R.string.ai_reset_soon, times.time(usage.resetAt))
    val label = stringResource(R.string.ai_bar_label)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val shape = TickTheme.shapes.pill
        Box(
            Modifier.fillMaxWidth().height(12.dp).clip(shape).background(colors.fill).semantics {
                contentDescription = label
                stateDescription = says
                progressBarRangeInfo = ProgressBarRangeInfo(share, 0f..1f)
            },
        ) { Box(Modifier.fillMaxWidth(share).fillMaxHeight().background(if (share >= AiBudget.WARN_AT) colors.bell else colors.accent, shape)) }
        Text(says, style = TickTheme.type.label, color = colors.text)
        Text((if (share >= 1f) stringResource(R.string.ai_used_up) + " " else "") + reset, style = TickTheme.type.meta, color = colors.muted)
    }
}
