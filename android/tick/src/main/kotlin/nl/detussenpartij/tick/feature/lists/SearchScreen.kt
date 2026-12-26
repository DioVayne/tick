package nl.detussenpartij.tick.feature.lists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.FirstUse
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.tasklist.DoneHits
import nl.detussenpartij.tick.core.tasklist.DoneSearcher
import nl.detussenpartij.tick.core.tasklist.LocalTaskActions
import nl.detussenpartij.tick.core.tasklist.RowSection
import nl.detussenpartij.tick.core.tasklist.SearchModel
import nl.detussenpartij.tick.core.tasklist.TaskList
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.rememberRowActions
import nl.detussenpartij.tick.core.tasklist.rememberRowSlots
import nl.detussenpartij.tick.core.tasklist.rememberTaskData

/**
 * Searching from [view] (the search field of the web app): the open tasks of that view are filtered while you type,
 * on the phone itself, on title and notes; a subtask that matches brings its parent. Under them the done tasks the
 * server finds, 50 at a time with "More results". From a list only that list is searched, from Today only Today (and
 * no done tasks), as in the web app.
 *
 * The rows are the rows of every list: ticking, Undo, the swipes and the menu work; only dragging to another place
 * does not, because a filtered list shows a part. Going back closes the search and the list below is as it was.
 *
 * @param typed a text to search for at once (the screen then opens on its results, without the keyboard).
 */
@Composable
internal fun SearchScreen(view: TaskView, typed: String = "") {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val repo = LocalRepository.current
    val actions = LocalTaskActions.current
    val data = rememberTaskData()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(typed, TextRange(typed.length))) }
    val query = remember { MutableStateFlow(field.text) }
    val searcher = remember(repo, scope) { DoneSearcher(scope, repo::searchDone) }
    val hits by searcher.hits.collectAsStateWithLifecycle()
    val model: SearchModel? by remember(data, view) { data.search(view, query, searcher.hits) }.collectAsStateWithLifecycle(null)
    val searching = field.text.isNotBlank()
    val first by remember(repo) { repo.firstUse }.collectAsStateWithLifecycle(FirstUse.UNKNOWN)
    // The keyboard comes up for a new search, not on coming back to one that has its words and results.
    val fresh = remember { field.text.isEmpty() }
    // Today has no done tasks to look for.
    LaunchedEffect(field.text, view) {
        query.value = field.text
        if (view != TaskView.Today) searcher.want(field.text, SearchText.list(view), atOnce = field.text == typed)
    }

    Column(Modifier.fillMaxSize().aboveKeyboard()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = sp.page, end = sp.pad, top = sp.tight, bottom = sp.tight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(sp.tight),
        ) {
            TickField(
                value = field,
                onValueChange = { field = it },
                label = stringResource(R.string.ui_search),
                hint = stringResource(R.string.ui_search_placeholder),
                focus = fresh,
                action = ImeAction.Search,
                onDone = { keyboard?.hide() },
                modifier = Modifier.weight(1f),
            )
            if (field.text.isNotEmpty()) {
                val clear = stringResource(R.string.nat_search_clear)
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { field = TextFieldValue() }.semantics { contentDescription = clear },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(TickIcons.Close, contentDescription = null, tint = colors.muted, modifier = Modifier.size(20.dp))
                }
            }
        }
        val m = model ?: return@Column
        val any = m.open.isNotEmpty() || m.done.isNotEmpty()
        val completed = stringResource(R.string.ui_completed)
        val note = if (searching && view != TaskView.Today) SearchText.note(hits, any) else SearchText.Note.NONE
        // Nothing found and no connection: one text in the middle, not a line far below it.
        val alone = !any && note == SearchText.Note.OFFLINE
        val notes: (LazyListScope.() -> Unit)? = if (note == SearchText.Note.NONE || alone) null else ({
            item(key = "note", contentType = "note") {
                val line = Modifier.fillMaxWidth().padding(horizontal = sp.page, vertical = sp.block)
                when (note) {
                    SearchText.Note.SEARCHING -> Text(stringResource(R.string.render_searching_done), style = type.label, color = colors.muted, modifier = line.semantics { liveRegion = LiveRegionMode.Polite })
                    SearchText.Note.LOADING_MORE -> Text(stringResource(R.string.render_loading), style = type.label, color = colors.muted, modifier = line.semantics { liveRegion = LiveRegionMode.Polite })
                    SearchText.Note.OFFLINE -> Text(stringResource(R.string.render_search_offline), style = type.label, color = colors.muted, modifier = line.semantics { liveRegion = LiveRegionMode.Polite })
                    SearchText.Note.FAILED -> Column(line.padding(bottom = sp.pad).semantics { liveRegion = LiveRegionMode.Assertive }) {
                        Text(stringResource(R.string.render_done_search_failed), style = type.label, color = colors.danger)
                        LinkButton(stringResource(R.string.render_retry)) { searcher.again() }
                    }
                    SearchText.Note.MORE -> Box(Modifier.fillMaxWidth().padding(horizontal = sp.page), contentAlignment = Alignment.CenterStart) {
                        LinkButton(stringResource(R.string.render_more_results)) { searcher.more() }
                    }
                    SearchText.Note.NONE -> Unit
                }
            }
        })
        TaskList(
            sections = remember(m.open, m.done, completed) { listOf(RowSection("open", m.open), RowSection("done", m.done, title = completed, quiet = true)) },
            tray = m.tray,
            actions = rememberRowActions(data, view, sortable = false),
            onUndo = remember(actions) { { id: String -> actions.undo(id); Unit } },
            onRefresh = remember(repo, searcher) { suspend { repo.refresh(); searcher.again() } },
            slots = rememberRowSlots(),
            empty = stringResource(SearchText.empty(view, searching, hits.status, known = first == FirstUse.KNOWN || first == FirstUse.TIP)) + if (alone) "\n" + stringResource(R.string.render_search_offline) else "",
            bottom = notes,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Words to tap in a line of the screen, 48 dp high. */
@Composable
private fun LinkButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = TickTheme.spacing.tight),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TickTheme.type.label, fontWeight = FontWeight.SemiBold, color = TickTheme.colors.link)
    }
}

/**
 * Keeps what is in this box above the keyboard. The box does not reach the bottom of the window (the bottom bar is
 * under it), so only the part of the keyboard that covers the box is padded away.
 */
@Composable
private fun Modifier.aboveKeyboard(): Modifier {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime.getBottom(density)
    var under by remember { mutableIntStateOf(0) }
    return onGloballyPositioned { box ->
        val window = box.findRootCoordinates().size.height
        under = (window - (box.positionInRoot().y + box.size.height)).toInt().coerceAtLeast(0)
    }.padding(bottom = with(density) { (keyboard - under).coerceAtLeast(0).toDp() })
}
