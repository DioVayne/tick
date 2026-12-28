package nl.detussenpartij.tick.feature.aimanager

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.RoundButton
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.logic.AiSort

/** `--aim-soft` and `--aim-ink`: the colour of Tidy up, soft for behind an icon and strong enough to read. */
internal val aimSoft: Color @Composable get() = lerp(TickTheme.colors.bg, TickTheme.colors.manager, 0.22f)
internal val aimInk: Color @Composable get() = lerp(TickTheme.colors.text, TickTheme.colors.manager, 0.55f)

internal fun iconOf(kind: AiSort.Kind): ImageVector = when (kind) {
    AiSort.Kind.SMALL -> TickIcons.Bolt
    AiSort.Kind.BIG -> TickIcons.Shrink
    AiSort.Kind.UNCLEAR -> TickIcons.Question
}

/**
 * The front page of Tidy up with the AI (`drawAsk` in public/aimanager.js): what it is about, then the question with a
 * card for every kind there is an old task of, or a big button while Tick is still sorting them, or that there is
 * nothing to do; at the bottom which tasks come here.
 *
 * While it is open the server sorts a portion of the old tasks at a time, as in the web app. What the phone knows of
 * its tasks is enough to show the page, so it is there without a connection too.
 */
@Composable
internal fun AskScreen(startAll: () -> Unit, settings: @Composable () -> Unit) {
    val help = LocalRepository.current.ai
    val nav = LocalNavigator.current
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(help, owner) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { help.sort() } }
    val data = rememberOldTasks()
    val old by data.old.collectAsStateWithLifecycle(null)
    val ask = remember(old) { old?.let(Ask::of) } ?: return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AskPage(ask, startAll, settings) { nav.open(AiManagerFeature.ROUND, it.name) }
    }
}

/** [AskScreen] without its wiring. */
@Composable
internal fun AskPage(ask: Ask, startAll: () -> Unit, settings: @Composable () -> Unit, onKind: (AiSort.Kind) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    Text(stringResource(R.string.aim_intro), style = type.body, color = colors.text)
    // On a wide screen two beside each other, without an arrow (`.aim-choices` from 1024 px).
    val wide = LocalWindowInfo.current.containerDpSize.width >= 1024.dp
    val cards = @Composable {
        if (!wide) for (kind in ask.counts.present) KindCard(kind, ask.counts.of(kind), Modifier.fillMaxWidth()) { onKind(kind) }
        else Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (pair in ask.counts.present.chunked(2)) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (kind in pair) KindCard(kind, ask.counts.of(kind), Modifier.weight(1f).fillMaxHeight(), arrow = false) { onKind(kind) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
    when (ask.mode) {
        Ask.Mode.EMPTY -> Text(stringResource(R.string.aim_empty), style = type.body, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.padding(vertical = 8.dp))
        Ask.Mode.START -> {
            MainButton(stringResource(R.string.aim_start), Modifier.widthIn(max = 480.dp), under = stringResource(R.string.aim_start_sub), onClick = startAll)
            if (ask.sorting) SortingLine(ask.done, ask.total)
            cards()
        }
        Ask.Mode.ASK -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.aim_ask_title), style = type.title, fontWeight = FontWeight.Bold, color = colors.text, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
                Text(stringResource(R.string.aim_ask_sub), style = type.body, color = colors.muted)
            }
            cards()
            RoundButton(stringResource(R.string.aim_all), onClick = startAll)
            if (ask.counts.half > 0) Text(stringResource(R.string.aim_half_hint), style = type.meta, color = colors.muted)
            Text(stringResource(R.string.aim_sorted_note), style = type.label, color = colors.muted)
        }
    }
    if (ask.rest && ask.mode != Ask.Mode.EMPTY) RestBox()
    WhichTasks(settings)
}

/** The button that matters most (`.aim-main`), in the colour of Tidy up. */
@Composable
internal fun MainButton(label: String, modifier: Modifier = Modifier, under: String? = null, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val shape = RoundedCornerShape(12.dp)
    val ink = colors.managerText
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (enabled) colors.manager else colors.manager.copy(alpha = 0.6f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = if (under != null) 64.dp else 52.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = type.body, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center)
            if (under != null) Text(under, style = type.label, fontWeight = FontWeight.Normal, color = ink, textAlign = TextAlign.Center)
        }
    }
}

/** "Tick is still sorting your old tasks", with a thin bar for how far it is. */
@Composable
private fun SortingLine(done: Int, total: Int) {
    val part = (done.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
    Column(
        Modifier.widthIn(max = 480.dp).fillMaxWidth().semantics(mergeDescendants = true) {
            liveRegion = LiveRegionMode.Polite
            progressBarRangeInfo = ProgressBarRangeInfo(part, 0f..1f)
        },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.aim_sorting), style = TickTheme.type.label, color = TickTheme.colors.muted)
        val shape = RoundedCornerShape(2.dp)
        Box(Modifier.fillMaxWidth().height(4.dp).clip(shape).background(TickTheme.colors.fill)) {
            Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(aimInk, shape))
        }
    }
}

/** A kind to choose, with how many there are. */
@Composable
private fun KindCard(kind: AiSort.Kind, n: Int, modifier: Modifier, arrow: Boolean = true, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val shape = RoundedCornerShape(12.dp)
    val (name, about) = when (kind) {
        AiSort.Kind.SMALL -> R.string.aim_c_small to R.string.aim_c_small_sub
        AiSort.Kind.BIG -> R.string.aim_c_big to R.string.aim_c_big_sub
        AiSort.Kind.UNCLEAR -> R.string.aim_c_unclear to R.string.aim_c_unclear_sub
    }
    Row(
        modifier.clip(shape).background(colors.card).border(1.dp, colors.line, shape).clickable(role = Role.Button, onClick = onClick).heightIn(min = 76.dp).padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SoftIcon(iconOf(kind), 40, 20)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val title = stringResource(name)
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(title) }
                    // The number stays with the last word.
                    withStyle(SpanStyle(color = colors.muted)) { append("\u00A0·\u00A0$n") }
                },
                style = type.body,
                color = colors.text,
            )
            Text(stringResource(about), style = type.label, color = colors.muted)
        }
        if (arrow) Icon(TickIcons.Chevron, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
    }
}

/** An icon in a soft circle. */
@Composable
internal fun SoftIcon(icon: ImageVector, size: Int, of: Int, soft: Color = aimSoft, ink: Color = aimInk) {
    Box(Modifier.size(size.dp).background(soft, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(of.dp))
    }
}

/** "Smart help is used up for today." */
@Composable
internal fun RestBox() {
    val colors = TickTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.fill).padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(TickIcons.Moon, contentDescription = null, tint = colors.muted, modifier = Modifier.padding(top = 2.dp).size(16.dp))
        Text(stringResource(R.string.aim_rest), style = TickTheme.type.label, color = colors.muted)
    }
}

/** "Which tasks come here?": after how many days, and from which lists; closed until it is tapped. */
@Composable
private fun WhichTasks(settings: @Composable () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(top = 12.dp)) {
        HorizontalDivider(color = colors.line)
        Row(
            Modifier
                .clip(TickTheme.shapes.small)
                .clickable(role = Role.Button) { open = !open }
                .semantics { if (open) collapse { open = false; true } else expand { open = true; true } }
                .heightIn(min = 48.dp)
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.aim_settings), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.text)
            Icon(TickIcons.Chevron, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp).rotate(if (open) -90f else 90f))
        }
        if (open) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.aim_settings_intro), style = type.label, color = colors.muted)
            settings()
        }
    }
}
