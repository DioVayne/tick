package nl.detussenpartij.tick.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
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
import nl.detussenpartij.tick.core.design.FieldHint
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.InTitleBar
import nl.detussenpartij.tick.core.nav.rememberClose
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
 * Searching from [view]. The field stands in the top bar, in the place of the title ([InTitleBar]), and the list stays
 * where it was, as in the web app (`openSearch` in public/app.js): the open tasks of that view are filtered while you type,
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

    val close = rememberClose()
    InTitleBar {
        SearchField(field, { field = it }, focus = fresh, onDone = { keyboard?.hide() }, onClose = { close() })
    }
    Column(Modifier.fillMaxSize().aboveKeyboard()) {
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

/**
 * The field in the top bar (`#search`): a quiet box with a line in the accent colour around it. Its cross takes the words
 * away, and closes the search when there are none.
 */
@Composable
private fun SearchField(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, focus: Boolean, onDone: () -> Unit, onClose: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val shape = TickTheme.shapes.control
    val label = stringResource(R.string.ui_search)
    val requester = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { requester.requestFocus() }
    // Drawn a little lower than it is for a finger: that has the whole 48 dp.
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.matchParentSize().padding(vertical = 4.dp).clip(shape).background(colors.fill).border(1.5.dp, colors.accent, shape))
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(start = 12.dp, top = 4.dp, bottom = 4.dp), contentAlignment = Alignment.CenterStart) {
                FieldHint(stringResource(R.string.ui_search_placeholder), typed = value.text.isNotEmpty(), style = type.body)
                BasicTextField(
                    value = value,
                    onValueChange = { next -> onChange(next.copy(text = next.text.replace("\n", " "))) },
                    singleLine = true,
                    textStyle = type.body.copy(color = colors.text),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onDone() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(requester).semantics { contentDescription = label },
                )
            }
            val clear = stringResource(if (value.text.isEmpty()) R.string.nat_search_close else R.string.nat_search_clear)
            Box(
                Modifier.size(48.dp).clickable(role = Role.Button) { if (value.text.isEmpty()) onClose() else onChange(TextFieldValue()) }.semantics { contentDescription = clear },
                contentAlignment = Alignment.Center,
            ) {
                Icon(TickIcons.Close, contentDescription = null, tint = colors.link, modifier = Modifier.size(18.dp))
            }
        }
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
