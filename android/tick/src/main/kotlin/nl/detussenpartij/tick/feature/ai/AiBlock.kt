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
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.taskedit.rememberTickZone
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.logic.AiBudget
import nl.detussenpartij.tick.tidyOn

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
    val on = remember(enabled, tidy) { features.switchable().count { it.id in AiFeature.FLAGS && it in enabled && (it.id != "aimanager" || tidy) } }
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
