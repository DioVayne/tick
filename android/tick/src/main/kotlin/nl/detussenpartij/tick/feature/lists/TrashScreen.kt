package nl.detussenpartij.tick.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZoneId
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.data.TrashState
import nl.detussenpartij.tick.core.design.BoxButton
import nl.detussenpartij.tick.core.design.BoxKind
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.aboveKeyboard
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.nav.InTitleBar
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.rowKey

/**
 * The trash (`renderTrash` in public/trash.js): what was deleted in the last 30 days, the newest first, each to put
 * back or to delete for good, and "Empty trash" for all of it. The trash lives on the server: without a connection
 * the screen says so, and shows what it fetched before. Pulling down fetches it again.
 *
 * @param search with the field to search in the place of the title: only what has the typed words in its title stays.
 *   "Empty trash" is for all of it then too, as in the web app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrashScreen(search: Boolean = false) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val repo = LocalRepository.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val motion = LocalMotion.current
    val state by repo.trash.collectAsStateWithLifecycle()
    val account by repo.account.collectAsStateWithLifecycle()
    val zone by repo.timeZone.collectAsStateWithLifecycle(ZoneId.systemDefault())
    val language = LocalConfiguration.current.locales[0].language
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    if (search) {
        val close = rememberClose()
        val keyboard = LocalSoftwareKeyboardController.current
        val fresh = remember { field.text.isEmpty() }
        InTitleBar { SearchField(field, { field = it }, focus = fresh, onDone = { keyboard?.hide() }, onClose = { close() }) }
    }
    val typed = field.text.trim()
    val rows = remember(state.tasks, account, zone, language, typed) {
        TrashRows.rows(TrashRows.found(state.tasks, typed), (account as? AccountState.LoggedIn)?.userId, TaskTimes(zone, language))
    }
    var refreshing by remember { mutableStateOf(false) }
    // What is asked before it happens: the id of the task to delete for good, or EVERYTHING.
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(repo) { repo.loadTrash() }

    // Not with the screen: emptying goes on when you leave, and what went wrong is said anyway.
    val work = LocalEditScope.current
    fun run(action: suspend () -> Online) {
        work.launch { OnlineText.failure(action(), offline = Say(R.string.trash_offline))?.let(context::say) }
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            scope.launch {
                refreshing = true
                try {
                    repo.loadTrash()
                } finally {
                    refreshing = false
                }
            }
        },
        modifier = Modifier.fillMaxSize().then(if (search) Modifier.aboveKeyboard() else Modifier),
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = sp.pad, end = sp.pad, top = sp.tight, bottom = 80.dp)) {
            val instead = TrashRows.instead(state) ?: R.string.render_nothing_found.takeIf { rows.isEmpty() }
            // Before the first answer there is nothing to explain yet: only "Loading…" or that it needs a connection.
            val known = state.status == TrashState.Status.OK || state.tasks.isNotEmpty()
            if (known) item(key = "head", contentType = "head") {
                // The explanation with "Empty trash" at its end (`.trash-head`); with large text the button goes under it.
                val clear = @Composable { if (state.tasks.isNotEmpty()) BoxButton(stringResource(R.string.trash_empty), { asking = EVERYTHING }, kind = BoxKind.Danger) }
                val head = Modifier.fillMaxWidth().padding(horizontal = sp.pad, vertical = sp.tight)
                val words = @Composable { width: Modifier ->
                    Column(width, verticalArrangement = Arrangement.spacedBy(sp.tight)) {
                        Text(stringResource(R.string.trash_hint), style = type.meta, color = colors.muted)
                        if (state.status == TrashState.Status.OFFLINE) Text(stringResource(R.string.trash_offline), style = type.meta, color = colors.muted)
                    }
                }
                if (largeText()) {
                    Column(head, horizontalAlignment = Alignment.End) {
                        words(Modifier.fillMaxWidth())
                        clear()
                    }
                } else {
                    Row(head, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sp.block)) {
                        words(Modifier.weight(1f))
                        clear()
                    }
                }
            }
            if (instead != null) item(key = "instead", contentType = "empty") {
                Box(Modifier.fillParentMaxHeight(if (known) 0.5f else 0.7f).fillMaxWidth().padding(horizontal = sp.page), contentAlignment = Alignment.Center) {
                    Text(stringResource(instead), style = type.body, color = colors.muted, textAlign = TextAlign.Center)
                }
            }
            items(rows, key = { rowKey(it.id) }, contentType = { "row" }) { row ->
                TrashCard(
                    row = row,
                    modifier = if (motion) Modifier.animateItem() else Modifier,
                    onRestore = { run { repo.restoreFromTrash(row.id) } },
                    onPurge = { asking = row.id },
                )
            }
        }
    }

    val asked = asking
    val cancel = stringResource(R.string.dialog_cancel)
    if (asked == EVERYTHING) {
        TickDialog(onDismiss = { asking = null }, title = stringResource(R.string.trash_empty), text = stringResource(R.string.trash_empty_text)) {
            DialogButton(stringResource(R.string.trash_empty), kind = ButtonKind.Danger) {
                asking = null
                // What is on the screen now, and nothing that was deleted meanwhile on another device.
                val seen = state.tasks.map { it.id }
                run {
                    repo.emptyTrash(seen).also {
                        // The screen shows the newest ones only; what lies under them was not seen, so it is not gone.
                        if (it is Online.Ok && seen.size >= TickRepository.TRASH_LIMIT && repo.trash.value.tasks.isNotEmpty()) context.say(Say(R.string.nat_trash_more))
                    }
                }
            }
            DialogButton(cancel, kind = ButtonKind.Ghost) { asking = null }
        }
    } else if (asked != null) {
        val row = rows.firstOrNull { it.id == asked }
        if (row == null) asking = null
        else TickDialog(
            onDismiss = { asking = null },
            title = stringResource(R.string.trash_purge),
            text = stringResource(if (row.foreign) R.string.trash_purge_shared_text else R.string.trash_purge_text, row.title),
        ) {
            DialogButton(stringResource(R.string.trash_purge), kind = ButtonKind.Danger) {
                asking = null
                run { repo.purgeTask(row.id) }
            }
            DialogButton(cancel, kind = ButtonKind.Ghost) { asking = null }
        }
    }
}

private const val EVERYTHING = "\u0000all"

/**
 * One deleted task (`li.trashed`): its title with what can be done with it in small boxes at the end of the line, and
 * under it when it was deleted and from which list. With large text the boxes go under all that.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrashCard(row: TrashRow, modifier: Modifier, onRestore: () -> Unit, onPurge: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val buttons = @Composable { width: Modifier ->
        FlowRow(width, horizontalArrangement = Arrangement.spacedBy(sp.gap, Alignment.End)) {
            val restore = stringResource(R.string.trash_restore)
            BoxButton(restore, onRestore, small = true, says = "$restore: ${row.title}")
            if (row.canPurge) {
                val purge = stringResource(R.string.trash_purge)
                BoxButton(purge, onPurge, kind = BoxKind.Danger, small = true, says = "$purge: ${row.title}")
            }
        }
    }
    val under = largeText()
    Column(modifier.padding(top = sp.gap).fillMaxWidth().clip(TickTheme.shapes.card).background(colors.fill).padding(start = sp.block, end = sp.pad, top = sp.tight, bottom = sp.pad)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sp.pad)) {
            Text(row.title, style = type.row, color = colors.text, modifier = Modifier.weight(1f).padding(vertical = sp.gap))
            if (!under) buttons(Modifier)
        }
        val deleted = stringResource(R.string.trash_deleted_at, row.deleted)
        Text(if (row.list != null) deleted + " · " + row.list else deleted, style = type.meta, color = colors.muted)
        if (under) buttons(Modifier.fillMaxWidth())
    }
}
