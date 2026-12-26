package nl.detussenpartij.tick.feature.share

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.sharing.Copies
import nl.detussenpartij.tick.core.sharing.CopyHeading
import nl.detussenpartij.tick.core.sharing.CopyMark
import nl.detussenpartij.tick.core.sharing.CopyMember
import nl.detussenpartij.tick.core.sharing.CopyRules
import nl.detussenpartij.tick.core.sharing.MemberRow
import nl.detussenpartij.tick.core.sharing.TaskShare
import nl.detussenpartij.tick.core.taskedit.LocalTimelineScope
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.taskedit.TimelineRow
import nl.detussenpartij.tick.core.taskedit.rememberTimelineFormats
import nl.detussenpartij.tick.core.tasklist.touchOfRow

/*
 * The copies of a task (public/copies.js): everyone has a task of their own, and sees of the others only the name,
 * that it is done, and how far it is. Never numbers: a small bar, or a tick. The mark on a row and the line "Copies"
 * in a task.
 */

internal object CopyIcons {
    /** Two sheets, one behind the other: the web app's `copy` (public/icons.js). */
    val Copy: ImageVector by lazy {
        ImageVector.Builder(name = "copy", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes("M10 9h9a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1h-9a1 1 0 0 1-1-1v-9a1 1 0 0 1 1-1zM5 15H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v1"),
                stroke = SolidColor(Color.Black), // replaced by the tint of Icon()
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
    }
}

/** "Copy, also with Alex", "Copy, waiting for Alex", or both (`copyLabel`). */
@Composable
internal fun copyLabel(mark: CopyMark): String = when (mark) {
    is CopyMark.Both -> stringResource(R.string.copy_row_both, mark.names, mark.waiting)
    is CopyMark.With -> stringResource(R.string.copy_row_with, mark.names)
    is CopyMark.Waiting -> stringResource(R.string.copy_row_waiting, mark.names)
}

/** How far, in words: "not started", "a quarter", "about half", "almost done" (`amount`). */
@Composable
internal fun amountText(progress: Double): String = stringResource(
    when (CopyRules.quarter(progress)) {
        0 -> R.string.copy_amount_0
        25 -> R.string.copy_amount_25
        50 -> R.string.copy_amount_50
        else -> R.string.copy_amount_75
    },
)

/** What a screen reader says for someone's copy: done, how far, or only busy when there is nothing to count (`ariaOf`). */
@Composable
internal fun copySays(member: CopyMember): String = when {
    member.done -> stringResource(R.string.copy_aria_done, member.name)
    member.progress == null -> stringResource(R.string.copy_aria_none, member.name)
    else -> stringResource(R.string.copy_aria_progress, member.name, amountText(member.progress ?: 0.0))
}

/** The small bar with how far someone is; it says nothing itself (what stands next to it does). */
@Composable
private fun CopyBar(progress: Double, width: Dp, height: Dp) {
    val colors = TickTheme.colors
    Box(Modifier.width(width).height(height).clip(RoundedCornerShape(50)).background(colors.accent.copy(alpha = 0.22f)).clearAndSetSemantics { }) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0.0, 1.0).toFloat()).background(colors.accent))
    }
}

/**
 * The mark of the copies on a row (`copyMeta` in copies.js): the two sheets in grey (shared has the two people), then
 * "Copy, waiting for Alex" while nobody took theirs, or a small label per person: "Alex ✓" when done, else the name
 * with a bar. A screen reader hears the sentence, and per label how far that person is.
 */
@Composable
internal fun CopyMarkView(task: Task) {
    val copies = remember(task.raw) { Copies.of(task) } ?: return
    val colors = TickTheme.colors
    val type = TickTheme.type
    val label = copyLabel(CopyRules.mark(copies))
    Row(Modifier.touchOfRow(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        // With labels behind it the icon carries the sentence; without them the sentence stands there as text.
        Icon(CopyIcons.Copy, contentDescription = label.takeIf { copies.members.isNotEmpty() }, tint = colors.muted, modifier = Modifier.size(13.dp))
        if (copies.members.isEmpty()) Text(label, style = type.meta, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    for (member in copies.members) {
        val says = copySays(member)
        val done = member.done
        Row(
            modifier = Modifier
                .touchOfRow()
                .clip(TickTheme.shapes.pill)
                .background(if (done) colors.ok.copy(alpha = 0.14f) else colors.text.copy(alpha = 0.07f))
                .padding(horizontal = 7.dp)
                .clearAndSetSemantics { contentDescription = says },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(if (done) member.name + " ✓" else member.name, style = type.meta, color = if (done) colors.ok else colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!done) member.progress?.let { CopyBar(it, 28.dp, 4.dp) }
        }
    }
}

/**
 * The line "Copies" in a task (`copyHeading` and `fillCopiesBox`): whose copy this is or whom copies went to, and
 * under it everyone with their state: done (and when), a bar with how far, or still waiting for an answer. Your own
 * copy is in the list too, as "You".
 */
@Composable
internal fun CopiesLine() {
    val task = LocalTimelineScope.current.task ?: return
    val copies = remember(task.raw) { Copies.of(task) } ?: return
    val repo = LocalRepository.current
    val open by repo.openTasks.collectAsStateWithLifecycle(emptyList())
    val formats = rememberTimelineFormats(during = false)
    val heading = remember(task.raw) { CopyRules.heading(copies, TaskShare.of(task)) }
    val openKids = open.count { it.parentId == task.id && !it.done }
    val mine = remember(task.description, copies.selfTotal, openKids) { CopyRules.ownProgress(task.description, copies.selfTotal, openKids) }
    val done = stringResource(R.string.copy_done)
    TimelineRow(
        icon = CopyIcons.Copy,
        tint = StepColors.share,
        lead = when (heading) {
            is CopyHeading.From -> stringResource(R.string.copy_from)
            is CopyHeading.SentTo -> stringResource(R.string.copy_sent_to)
            CopyHeading.Plain -> stringResource(R.string.copy_heading)
        },
        value = when (heading) {
            is CopyHeading.From -> heading.name
            is CopyHeading.SentTo -> heading.names
            CopyHeading.Plain -> null
        },
        on = true,
        body = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.copy_hint), style = TickTheme.type.meta, color = TickTheme.colors.muted)
                for (member in copies.members) {
                    CopyRow(member.name, member.done, member.doneAt?.let { stringResource(R.string.copy_done_at, formats.time(it)) } ?: done, member.progress)
                }
                CopyRow(stringResource(R.string.share_you), task.done, task.doneAt?.let { stringResource(R.string.copy_done_at, formats.time(it)) } ?: done, mine)
                for (name in copies.pending) MemberRow(name, stringResource(R.string.share_pending))
            }
        },
    )
}

/** One person of the list: the name, and "✓ done" in green ([doneText]) or the bar with how far, in words under the name. */
@Composable
private fun CopyRow(name: String, done: Boolean, doneText: String, progress: Double?) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics(mergeDescendants = true) { },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(name, style = type.row, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            when {
                done -> Text(doneText, style = type.meta, color = colors.ok)
                progress != null -> Text(amountText(progress), style = type.meta, color = colors.muted)
            }
        }
        if (!done && progress != null) CopyBar(progress, 100.dp, 6.dp)
    }
}
