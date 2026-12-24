package nl.detussenpartij.tick.feature.today

import androidx.activity.compose.ReportDrawn
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.logic.Today
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Today: the tasks that are overdue and the ones for today, earliest first.
 *
 * @param now the moment to draw for, and [zone] the time zone that decides where today starts; both are passed in so
 *   a test or screenshot can pin them. (The zone becomes Tick's time zone setting once the app knows it.)
 * @param tasks example tasks for now.
 */
@Composable
fun TodayScreen(
    now: Instant = remember { Instant.now() },
    zone: ZoneId = remember { ZoneId.systemDefault() },
    tasks: List<PreviewData.Task> = remember(now, zone) { PreviewData.tasks(now, zone) },
) {
    val sections = remember(tasks, now, zone) { Today.sections(tasks, justDone = emptySet(), now = now, zone = zone) }
    val time = remember(zone) { DateTimeFormatter.ofPattern("HH:mm").withZone(zone) }
    val spacing = TickTheme.spacing

    // The list below is all there is to wait for: tell the system (and the start timer) the screen is complete.
    ReportDrawn()

    if (sections.late.isEmpty() && sections.today.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(spacing.page), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.today_empty), style = TickTheme.type.body, color = TickTheme.colors.muted)
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = spacing.pad, vertical = spacing.tight),
    ) {
        if (sections.late.isNotEmpty()) {
            item(key = "head-late", contentType = "head") { SectionHead(stringResource(R.string.today_late), TickTheme.colors.danger) }
            items(sections.late, key = { it.id }, contentType = { "task" }) { TaskRow(it, time.format(it.remindAt), late = true) }
        }
        if (sections.today.isNotEmpty()) {
            item(key = "head-today", contentType = "head") { SectionHead(stringResource(R.string.today_title), TickTheme.colors.text) }
            items(sections.today, key = { it.id }, contentType = { "task" }) { TaskRow(it, time.format(it.remindAt), late = false) }
        }
    }
}

@Composable
private fun SectionHead(text: String, color: Color) {
    Text(
        text = text,
        style = TickTheme.type.label,
        fontWeight = FontWeight.Bold,
        color = color,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = TickTheme.spacing.pad, end = TickTheme.spacing.pad, top = TickTheme.spacing.block, bottom = TickTheme.spacing.gap)
            .semantics { heading() },
    )
}

/** A task row as a picture of what is coming: the box does not tick yet. */
@Composable
private fun TaskRow(task: PreviewData.Task, time: String, late: Boolean) {
    val colors = TickTheme.colors
    val spacing = TickTheme.spacing
    val title = stringResource(task.title)
    val check = stringResource(R.string.render_check_named, title)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = spacing.touch)
            .padding(horizontal = spacing.gap, vertical = spacing.rowPad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.gap),
    ) {
        Box(
            Modifier
                .padding(horizontal = spacing.tight)
                .size(18.dp)
                .border(1.5.dp, colors.muted, TickTheme.shapes.check)
                .semantics { contentDescription = check },
        )
        Column(Modifier.weight(1f).padding(vertical = spacing.tight)) {
            Text(title, style = TickTheme.type.row, color = colors.text)
            Text(time, style = TickTheme.type.meta, color = if (late) colors.danger else colors.muted)
        }
    }
}
