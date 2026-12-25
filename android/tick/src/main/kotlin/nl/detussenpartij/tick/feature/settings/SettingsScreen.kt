package nl.detussenpartij.tick.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.CardRow
import nl.detussenpartij.tick.core.design.GroupHeading
import nl.detussenpartij.tick.core.design.RowCard
import nl.detussenpartij.tick.core.design.RowDivider
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.perf.StartTimer
import nl.detussenpartij.tick.core.pickers.isWideWindow
import nl.detussenpartij.tick.core.sync.AsideChange
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import java.time.Instant
import java.time.ZoneId

/**
 * Settings. On a phone the list of blocks ([arg] is null) or one block as a screen of its own ([arg] is its id, the
 * top bar has its name and the way back). In a wide window both next to each other: the list on the left, the block
 * that is chosen on the right (Display to begin with), so going back leaves Settings in one step.
 *
 * Changes the server did not take stand on top of the list while there are any (the mark in the top bar leads here).
 */
@Composable
internal fun SettingsScreen(arg: String? = null) {
    val nav = LocalNavigator.current
    val features = LocalFeatures.current
    val sections = SettingsBlocks.all()
    // A row that names a screen of its own opens that screen, when it exists (its feature may draw it elsewhere).
    fun screenOf(section: SettingsSection): String? = section.opens?.takeIf { features?.destination(it) != null }

    if (isWideWindow()) {
        var chosen by rememberSaveable(arg) { mutableStateOf(arg ?: SettingsBlocks.DISPLAY) }
        val open = sections.firstOrNull { it.id == chosen } ?: sections.first { it.id == SettingsBlocks.DISPLAY }
        Row(Modifier.fillMaxSize()) {
            SettingsList(
                sections = sections,
                selected = open.id,
                modifier = Modifier.width(LIST_WIDTH).fillMaxHeight(),
                onOpen = { section -> screenOf(section)?.let { nav.open(it) } ?: run { chosen = section.id } },
            )
            Box(Modifier.width(1.dp).fillMaxHeight().background(TickTheme.colors.line))
            // Every block keeps its own place on the page.
            key(open.id) { BlockPage(open, heading = true, modifier = Modifier.weight(1f).fillMaxHeight()) }
        }
    } else if (arg == null) {
        SettingsList(sections, selected = null, modifier = Modifier.fillMaxSize()) { section ->
            screenOf(section)?.let { nav.open(it) } ?: nav.open(Dest.SETTINGS, section.id)
        }
    } else {
        val open = sections.firstOrNull { it.id == arg }
        // A block whose feature was switched off meanwhile: back to the list.
        if (open == null) LaunchedEffect(arg) { nav.back() } else BlockPage(open, heading = false, modifier = Modifier.fillMaxSize())
    }
}

private val LIST_WIDTH = 340.dp

/** The widest a block is drawn: in a very wide window the text does not run from edge to edge. */
private val BLOCK_WIDTH = 640.dp

/** The list of blocks: the changes that were not saved, then a card of rows per group. */
@Composable
private fun SettingsList(sections: List<SettingsSection>, selected: String?, modifier: Modifier = Modifier, onOpen: (SettingsSection) -> Unit) {
    val sp = TickTheme.spacing
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    val new = stringResource(R.string.nat_news_new)
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = sp.page).padding(top = sp.tight, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(sp.page),
    ) {
        if (sync.aside.isNotEmpty()) {
            AsideCard(sync.aside, onRetry = { scope.launch { repo.retryAside(it.seq) } }, onDrop = { scope.launch { repo.dropAside(it.seq) } })
        }
        for ((group, rows) in remember(sections) { SettingsBlocks.rows(sections) }) {
            Column(verticalArrangement = Arrangement.spacedBy(sp.gap)) {
                when (group) {
                    SettingsGroup.Use -> GroupHeading(stringResource(R.string.set_group_use))
                    SettingsGroup.You -> GroupHeading(stringResource(R.string.set_group_you))
                    SettingsGroup.Admin -> GroupHeading(stringResource(R.string.set_group_admin))
                    SettingsGroup.Top, SettingsGroup.Display -> Unit
                }
                RowCard {
                    rows.forEachIndexed { at, section ->
                        if (at > 0) RowDivider()
                        CardRow(
                            title = section.title(),
                            icon = section.icon ?: TickIcons.Settings,
                            subtitle = section.subtitle?.invoke(),
                            selected = section.id == selected,
                            mark = new.takeIf { section.dot?.invoke() == true },
                            onClick = { onOpen(section) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * One block as a page. Settings' own blocks draw their own cards; the block of a feature stands in one card, as it
 * was made for.
 *
 * @param heading with the name of the block above it (next to the list; on a phone the top bar has it).
 */
@Composable
private fun BlockPage(section: SettingsSection, heading: Boolean, modifier: Modifier = Modifier) {
    val sp = TickTheme.spacing
    val colors = TickTheme.colors
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = sp.page).padding(top = sp.tight, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(sp.block),
    ) {
        Column(Modifier.widthIn(max = BLOCK_WIDTH), verticalArrangement = Arrangement.spacedBy(sp.block)) {
            if (heading) Text(section.title(), style = TickTheme.type.heading, color = colors.text, modifier = Modifier.semantics { heading() })
            if (SettingsBlocks.isOwn(section)) {
                section.content()
            } else {
                val shape = TickTheme.shapes.card
                Column(
                    modifier = Modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.dp, colors.line, shape).padding(sp.block),
                    verticalArrangement = Arrangement.spacedBy(sp.pad),
                ) { section.content() }
            }
        }
    }
}

/** The account on this phone: who is logged in and where, and logging out (with what would be lost). */
@Composable
internal fun AccountBlock() {
    val sp = TickTheme.spacing
    val colors = TickTheme.colors
    val type = TickTheme.type
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val account by repo.account.collectAsStateWithLifecycle()
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    val userName by repo.userName.collectAsStateWithLifecycle(null)
    var confirmLogout by rememberSaveable { mutableStateOf(false) }
    val host = (account as? AccountState.LoggedIn)?.base.orEmpty().substringAfter("://")

    RowCard {
        userName?.let { CardRow(title = stringResource(R.string.nat_phone_user), icon = TickIcons.User, subtitle = it, strong = false) }
        if (userName != null) RowDivider()
        CardRow(title = stringResource(R.string.set_address), icon = TickIcons.Info, subtitle = host, strong = false)
    }
    OutlinedButton(onClick = { confirmLogout = true }, shape = TickTheme.shapes.control, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.ui_logout), style = type.label, color = colors.danger)
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(stringResource(R.string.nat_logout_confirm), style = type.heading) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(sp.pad)) {
                    Text(stringResource(R.string.nat_logout_note), style = type.body)
                    if (sync.unsent > 0) Text(stringResource(R.string.nat_logout_unsent, sync.unsent.toString()), style = type.body, color = colors.danger)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    // More that was not sent than the question said: ask again, with the right number.
                    scope.launch { if (!repo.logout(agreed = sync.unsent)) confirmLogout = true }
                }) { Text(stringResource(R.string.ui_logout), color = colors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text(stringResource(R.string.dialog_cancel)) } },
            containerColor = colors.card,
        )
    }
}

/** About the app: the version, how fast it started, and when it last had what the server has. */
@Composable
internal fun AboutBlock() {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val repo = LocalRepository.current
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    val zone by repo.timeZone.collectAsStateWithLifecycle(ZoneId.systemDefault())
    val shape = TickTheme.shapes.card
    Column(
        modifier = Modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.dp, colors.line, shape).padding(sp.block),
        verticalArrangement = Arrangement.spacedBy(sp.pad),
    ) {
        Text(stringResource(R.string.nat_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString()), style = type.label, color = colors.text)
        val first = StartTimer.toFirstFrameMs
        val full = StartTimer.toFullyDrawnMs
        if (first != null && full != null) {
            Text(stringResource(R.string.nat_start_times, first.toString(), full.toString()), style = type.meta, color = colors.muted)
        }
        val language = LocalConfiguration.current.locales[0].language
        val last = sync.lastSync?.let { remember(zone, language) { TaskTimes(zone, language) }.full(Instant.ofEpochMilli(it)) }
        Text(
            text = if (last != null) stringResource(R.string.nat_last_sync, last) else stringResource(R.string.nat_never_synced),
            style = type.meta,
            color = colors.muted,
        )
    }
}

/** The changes the server did not take: which task, why, and the two ways out. */
@Composable
private fun AsideCard(changes: List<AsideChange>, onRetry: (AsideChange) -> Unit, onDrop: (AsideChange) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    Column(verticalArrangement = Arrangement.spacedBy(sp.gap)) {
        Text(
            text = stringResource(R.string.nat_aside_title),
            style = type.label,
            fontWeight = FontWeight.Bold,
            color = colors.danger,
            modifier = Modifier.padding(horizontal = sp.tight).semantics { heading() },
        )
        Column(
            modifier = Modifier.fillMaxWidth().clip(TickTheme.shapes.card).background(colors.fill).padding(sp.block),
            verticalArrangement = Arrangement.spacedBy(sp.pad),
        ) {
            Text(stringResource(R.string.nat_aside_note), style = type.meta, color = colors.muted)
            for (change in changes) {
                val known = SettingsText.known(change.errorKey)
                val reason = if (known != null) stringResource(known) else SettingsText.reason(change)
                Column(verticalArrangement = Arrangement.spacedBy(sp.hair)) {
                    if (change.title.isNotBlank()) Text(change.title, style = type.row, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.store_change_refused, reason), style = type.meta, color = colors.muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(sp.pad)) {
                        TextButton(onClick = { onRetry(change) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.render_retry), color = colors.link) }
                        TextButton(onClick = { onDrop(change) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.nat_aside_drop), color = colors.danger) }
                    }
                }
            }
        }
    }
}
