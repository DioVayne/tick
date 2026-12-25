package nl.detussenpartij.tick.feature.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickSheet
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.tasklist.ListColors
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.TaskView
import java.time.Instant
import java.time.ZoneId

/**
 * The sheet for a new task, above the keyboard: the title, the list it goes to and, on Today, the time it gets (the
 * next whole hour, as a chip that can be taken off). Save and the keyboard's own button save the task; the sheet stays
 * open and empty for the next one, as the composer of the web app does. An empty title saves nothing: the keyboard's
 * button then closes the sheet.
 *
 * What is typed and chosen survives a rotation and the system stopping the app. Under the chips there is room for the
 * lines features add to a new task (`Feature.timelineLines`: repeat, place, …).
 */
@Composable
internal fun AddSheet(view: TaskView) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val nav = LocalNavigator.current
    val repo = LocalRepository.current
    val actions = LocalTaskActions.current
    val clock = LocalClock.current
    val features = LocalFeatures.current
    var title by rememberSaveable { mutableStateOf("") }
    var list by rememberSaveable { mutableStateOf(AddDefaults.list(view)) }
    var timed by rememberSaveable { mutableStateOf(AddDefaults.timed(view)) }
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val zone by repo.timeZone.collectAsStateWithLifecycle(ZoneId.systemDefault())
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun save() {
        val name = AddDefaults.title(title)
        if (name == null) {
            nav.back()
            return
        }
        actions.add(name, list, if (timed) AddDefaults.time(Instant.ofEpochMilli(clock()), zone) else null)
        title = ""
    }

    TickSheet(onDismiss = { nav.back() }) {
        val placeholder = when {
            view == TaskView.Today && timed -> stringResource(R.string.today_add_placeholder)
            list != Task.INBOX -> stringResource(R.string.sidebar_add_to_list, list)
            else -> stringResource(R.string.ui_new_task_placeholder)
        }
        Box(Modifier.fillMaxWidth().padding(start = sp.page, end = sp.page, top = sp.page, bottom = sp.pad)) {
            if (title.isEmpty()) Text(placeholder, style = type.body, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = title,
                onValueChange = { title = it.replace("\n", " ") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp).focusRequester(focus).semantics { contentDescription = placeholder },
                textStyle = type.body.copy(color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                maxLines = 4,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = sp.block, end = sp.page, bottom = sp.block),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(sp.pad),
        ) {
            // The chips take what Save leaves, and go under each other when they do not fit next to each other (large text).
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(sp.pad),
                verticalArrangement = Arrangement.spacedBy(sp.gap),
            ) {
                ListChip(list, lists.map { it.name }, onPick = { list = it })
                if (timed) {
                    val language = LocalConfiguration.current.locales[0].language
                    val at = remember(zone, language) { TaskTimes(zone, language) }.time(AddDefaults.time(Instant.ofEpochMilli(clock()), zone))
                    TimeChip(at, onRemove = { timed = false })
                }
            }
            Button(
                onClick = { save() },
                enabled = AddDefaults.title(title) != null,
                shape = TickTheme.shapes.control,
                modifier = Modifier.heightIn(min = 44.dp),
            ) {
                Text(stringResource(R.string.ui_add), style = type.label, maxLines = 1, softWrap = false)
            }
        }
        // The lines features add to a new task.
        if (features != null) {
            val enabled by features.enabledFlow.collectAsState()
            val lines = remember(enabled) { enabled.flatMap { it.timelineLines() }.sortedBy { it.order } }
            if (lines.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal = sp.page).padding(bottom = sp.block)) {
                for (line in lines) line.content(null)
            }
        }
    }
}

/** The list the task goes to ("In Inbox"); a tap offers the other lists. */
@Composable
private fun ListChip(list: String, names: List<String>, onPick: (String) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    var open by remember { mutableStateOf(false) }
    val all = remember(names, list) { if (list in names) names else names + list }
    val listColors = remember(all) { ListColors.map(all) }
    val pick = stringResource(R.string.lists_pick)
    Box {
        Row(
            modifier = Modifier
                .clip(TickTheme.shapes.pill)
                .background(colors.fill)
                .clickable(role = Role.Button, onClickLabel = pick) { open = true }
                .heightIn(min = 44.dp)
                .padding(horizontal = sp.block),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(sp.gap),
        ) {
            Text(stringResource(R.string.add_in), style = type.meta, color = colors.muted)
            Dot(listColors[list]?.let { Color(it) } ?: colors.muted)
            Text(list, style = type.meta, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 130.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = colors.card) {
            for (name in all) {
                DropdownMenuItem(
                    text = { Text(name, style = type.row, color = colors.text) },
                    leadingIcon = { Dot(listColors[name]?.let { Color(it) } ?: colors.muted) },
                    onClick = {
                        onPick(name)
                        open = false
                    },
                )
            }
        }
    }
}

@Composable
private fun Dot(color: Color) {
    Box(Modifier.size(9.dp).clip(CircleShape).background(color))
}

/** "15:00 for today", with a cross that takes the time off. */
@Composable
private fun TimeChip(time: String, onRemove: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val remove = stringResource(R.string.nat_remove_time)
    Row(
        modifier = Modifier.clip(TickTheme.shapes.pill).background(colors.fill).heightIn(min = 44.dp).padding(start = sp.block),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(sp.tight),
    ) {
        Icon(TickIcons.Bell, contentDescription = null, tint = colors.bell, modifier = Modifier.size(14.dp))
        Text(time, style = type.meta, color = colors.bell)
        Text(stringResource(R.string.today_add_note), style = type.meta, color = colors.muted, maxLines = 1)
        Box(
            Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onRemove).semantics { contentDescription = remove },
            contentAlignment = Alignment.Center,
        ) {
            Icon(TickIcons.Close, contentDescription = null, tint = colors.muted, modifier = Modifier.size(14.dp))
        }
    }
}
