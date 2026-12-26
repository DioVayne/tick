package nl.detussenpartij.tick.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.data.TrashState
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.core.tasklist.rowKey
import java.time.ZoneId

/**
 * The trash (`renderTrash` in public/trash.js): what was deleted in the last 30 days, the newest first, each to put
 * back or to delete for good, and "Empty trash" for all of it. The trash lives on the server: without a connection
 * the screen says so, and shows what it fetched before. Pulling down fetches it again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrashScreen() {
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
    val rows = remember(state.tasks, account, zone, language) {
        TrashRows.rows(state.tasks, (account as? AccountState.LoggedIn)?.userId, TaskTimes(zone, language))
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
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = sp.pad, end = sp.pad, top = sp.tight, bottom = 80.dp)) {
            val instead = TrashRows.instead(state)
            // Before the first answer there is nothing to explain yet: only "Loading…" or that it needs a connection.
            val known = state.status == TrashState.Status.OK || state.tasks.isNotEmpty()
            if (known) item(key = "head", contentType = "head") {
                Column(Modifier.fillMaxWidth().padding(horizontal = sp.pad, vertical = sp.pad), verticalArrangement = Arrangement.spacedBy(sp.block)) {
                    Text(stringResource(R.string.trash_hint), style = type.label, color = colors.muted)
                    if (state.status == TrashState.Status.OFFLINE) Text(stringResource(R.string.trash_offline), style = type.label, color = colors.muted)
                    if (rows.isNotEmpty()) SmallButton(stringResource(R.string.trash_empty), danger = true) { asking = EVERYTHING }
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

/** One deleted task: its title, when it was deleted and from which list, and what can be done with it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrashCard(row: TrashRow, modifier: Modifier, onRestore: () -> Unit, onPurge: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    Column(
        modifier = modifier.padding(top = sp.gap).fillMaxWidth().clip(TickTheme.shapes.card).background(colors.fill).padding(start = sp.block, end = sp.tight, top = sp.block),
        verticalArrangement = Arrangement.spacedBy(sp.hair),
    ) {
        Text(row.title, style = type.row, color = colors.text)
        val deleted = stringResource(R.string.trash_deleted_at, row.deleted)
        Text(if (row.list != null) deleted + " · " + row.list else deleted, style = type.small, color = colors.muted)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(sp.pad, Alignment.End)) {
            val restore = stringResource(R.string.trash_restore)
            SmallButton(restore, description = "$restore: ${row.title}", onClick = onRestore)
            if (row.canPurge) {
                val purge = stringResource(R.string.trash_purge)
                SmallButton(purge, danger = true, description = "$purge: ${row.title}", onClick = onPurge)
            }
        }
    }
}

/** A quiet button in a line of text: the words in the link colour (red when it destroys something), 48 dp to touch. */
@Composable
private fun SmallButton(label: String, danger: Boolean = false, description: String? = null, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(
        modifier = Modifier
            .clip(TickTheme.shapes.control)
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = TickTheme.spacing.pad),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TickTheme.type.label, fontWeight = FontWeight.SemiBold, color = if (danger) colors.danger else colors.link)
    }
}
