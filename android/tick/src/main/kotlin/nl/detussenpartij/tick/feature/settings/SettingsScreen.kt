package nl.detussenpartij.tick.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.LoginNote
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.BOX_GAP
import nl.detussenpartij.tick.core.design.FieldHint
import nl.detussenpartij.tick.core.design.LocalSettingTarget
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.ROW_GAP
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.RowDivider
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.RowIcon
import nl.detussenpartij.tick.core.design.RowTint
import nl.detussenpartij.tick.core.design.SettingSpot
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.settingsPage
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.InTitleBar
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.LocalOwnBar
import nl.detussenpartij.tick.core.nav.LocalUnderneath
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.nav.screenWidth
import nl.detussenpartij.tick.core.pickers.isWideWindow
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.sync.AsideChange
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.web.rememberRelogin
import nl.detussenpartij.tick.why

/**
 * Settings. On a phone the start screen ([arg] is null: the search field and a row per subject), or what [arg] names as
 * a page of its own: a group, a setting (its group, opened at it) or the page of a section (see
 * [SettingsBlocks.find]); the top bar has the field or the name of the page, and the way back. In a wide window both next to each other: the
 * start screen on the left, what is chosen on the right (Display to begin with), so going back leaves Settings.
 *
 * The screens draw what the sections say ([SettingsSection]) and know no feature by name.
 */
@Composable
internal fun SettingsScreen(arg: String? = null) {
    val nav = LocalNavigator.current
    val close = rememberClose()
    val sections = SettingsBlocks.all()

    // Both are kept here, so they are still there when the phone or tablet is turned and the other layout comes.
    val typed = rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    // The page that was chosen beside the start screen, if another one than [arg].
    var beside by rememberSaveable(arg) { mutableStateOf<String?>(null) }

    // Between the menu and the third column of a tablet there is not always room for both.
    if (isWideWindow() && screenWidth() >= TWO_PANES) {
        val chosen = beside ?: arg ?: SettingsBlocks.arg(SettingsGroup.Display)
        val spot = SettingsBlocks.find(chosen, sections) ?: SettingsSpot(SettingsGroup.Display)
        val open: (String, String?) -> Unit = { dest, to -> if (dest == Dest.SETTINGS && to != null) beside = to else nav.open(dest, to) }
        // Back from the page of a section leads to its group, as on a phone.
        BackHandler(enabled = spot.page && chosen != arg) { beside = SettingsBlocks.arg(spot.group) }
        Row(Modifier.fillMaxSize().background(TickTheme.settingsPage)) {
            StartPage(sections, typed, selected = spot.group, modifier = Modifier.width(LIST_WIDTH).fillMaxHeight(), onOpen = open)
            Box(Modifier.width(1.dp).fillMaxHeight().background(TickTheme.colors.line))
            // Every screen keeps its own place on the page.
            key(chosen) { SpotPage(spot, sections, title = true, modifier = Modifier.weight(1f).fillMaxHeight(), onOpen = open) }
        }
        return
    }
    // The window got narrow: the page that was chosen is the one that shows.
    beside?.let { page ->
        LaunchedEffect(page) {
            beside = null
            if (page != arg) if (arg == null) nav.open(Dest.SETTINGS, page) else nav.replace(Dest.SETTINGS, arg, page)
        }
    }
    if (arg == null) {
        StartPage(sections, typed, selected = null, modifier = Modifier.fillMaxSize().background(TickTheme.settingsPage), onOpen = nav::open)
    } else {
        val spot = SettingsBlocks.find(arg, sections)
        // What its feature took along when it was switched off: back to where it was opened from.
        if (spot == null) LaunchedEffect(arg) { close() } else SpotPage(spot, sections, title = false, modifier = Modifier.fillMaxSize().background(TickTheme.settingsPage), onOpen = nav::open)
    }
}

/** The name of what [arg] opens, for the top bar. */
@Composable
internal fun settingsTitle(arg: String?): String {
    val spot = arg?.let { SettingsBlocks.find(it, SettingsBlocks.all()) } ?: return stringResource(R.string.set_title)
    return stringResource(spot.section?.takeIf { spot.page }?.title ?: SettingsBlocks.title(spot.group))
}

private val LIST_WIDTH = 340.dp
private val TWO_PANES = 600.dp

/** The widest a page is drawn: in a very wide window the text does not run from edge to edge. */
private val PAGE_WIDTH = 640.dp

// ---------- the start screen ----------

/**
 * The search field (on a phone in the top bar), what needs attention (what does not work and can be solved: [SettingsSection.notice]; changes that
 * were not saved), what is often used ([OftenUsed]) and a row per group with how it stands, in the boxes of [SettingsBlocks.boxes]. While
 * something is typed only what the search finds.
 *
 * @param typed what is in the search field.
 * @param onOpen opens a screen: the id of a destination and its argument.
 */
@Composable
private fun StartPage(sections: List<SettingsSection>, typed: MutableState<TextFieldValue>, selected: SettingsGroup?, modifier: Modifier = Modifier, onOpen: (String, String?) -> Unit) {
    val sp = TickTheme.spacing
    val repo = LocalRepository.current
    // Not the scope of this screen: what is tried again or discarded is, also when the screen goes at once.
    val scope = LocalEditScope.current
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    var query by typed
    val searching = query.text.isNotBlank()
    // Back first ends the search.
    BackHandler(enabled = query.text.isNotEmpty()) { query = TextFieldValue("") }
    // On a phone the field stands in the top bar, in the place of the title: that is still what the screen is called.
    // The bar is drawn before this page, so the field there reads what was typed itself.
    val inBar = LocalOwnBar.current
    val title = stringResource(R.string.set_title)
    if (inBar) InTitleBar { SearchField(query, { query = it }, Modifier.padding(end = sp.page - sp.hair)) }
    Column(if (inBar) modifier.semantics { paneTitle = title } else modifier) {
        if (!inBar) SearchField(query, { query = it }, Modifier.padding(horizontal = sp.page).padding(top = sp.pad, bottom = sp.gap))
        // The results start at the top, and the groups are where they were when the search ends.
        key(searching) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = sp.page).padding(top = sp.gap, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(BOX_GAP),
            ) {
                if (searching) {
                    Results(query.text, sections, onOpen)
                } else {
                    for (section in sections) section.notice?.let { key(section.id) { it() } }
                    if (sync.aside.isNotEmpty()) {
                        AsideCard(sync.aside, onRetry = { scope.launch { repo.retryAside(it.seq) } }, onDrop = { scope.launch { repo.dropAside(it.seq) } })
                    }
                    OftenUsed(onOpen)
                    for (box in SettingsBlocks.boxes(sections)) RowGroup {
                        for (group in box) key(group) { GroupRow(group, sections, selected == group) { onOpen(Dest.SETTINGS, SettingsBlocks.arg(group)) } }
                    }
                }
            }
        }
    }
}

/**
 * How [group] stands, in one line: what the first of its sections says that says anything ([SettingsSection.line]), or
 * else what is in it. That is also there while the phone does not know how it stands, but not in the first moment: what
 * comes from the phone itself is there within a few frames, and a line that changes at once is restless. Until then the
 * line is empty and has its height. It is a warning when the section says so.
 */
@Composable
internal fun groupLine(group: SettingsGroup, sections: List<SettingsSection>): SettingsLine.Says {
    var line: SettingsLine = SettingsLine.None
    for (section in sections) if (line == SettingsLine.None && section.group == group) key(section.id) { line = section.line?.invoke() ?: SettingsLine.None }
    val unknown = line == SettingsLine.Unknown
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(unknown) {
        if (!unknown) return@LaunchedEffect
        val from = withFrameNanos { it }
        while (withFrameNanos { it } - from < WAIT_NS) Unit
        waited = true
    }
    return when (val now = line) {
        is SettingsLine.Says -> now
        SettingsLine.None -> SettingsLine.Says(stringResource(SettingsBlocks.look(group).about))
        SettingsLine.Unknown -> SettingsLine.Says(if (waited) stringResource(SettingsBlocks.look(group).about) else "")
    }
}

private const val WAIT_NS = 300_000_000L

/** The row of [group]: its icon, its name and how it stands. The account has the name of who is logged in. */
@Composable
private fun GroupRow(group: SettingsGroup, sections: List<SettingsSection>, selected: Boolean = false, onClick: () -> Unit) {
    val look = SettingsBlocks.look(group)
    if (group == SettingsGroup.Account) {
        val (name, address) = whoAndWhere()
        OpenRow(name ?: stringResource(look.title), address, RowIcon.Letter(name ?: address), selected = selected, onClick = onClick)
        return
    }
    val new = sections.filter { it.group == group }.map { key(it.id) { it.dot?.invoke() == true } }.any { it }
    val line = groupLine(group, sections)
    OpenRow(
        title = stringResource(look.title),
        state = line.text,
        warning = line.text.takeIf { line.warning },
        icon = RowIcon.Circle(look.icon, if (line.warning) RowTint.Amber else look.tint),
        selected = selected,
        dot = if (new) stringResource(R.string.nat_news_new) else null,
        onClick = onClick,
    )
}

// ---------- the search ----------

@Composable
private fun SearchField(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val shape = CircleShape
    val focus = LocalFocusManager.current
    val label = stringResource(R.string.nat_set_search)
    val underneath = LocalUnderneath.current
    val typed = value.text.isNotEmpty()
    Row(
        modifier = modifier.fillMaxWidth().clip(shape).background(colors.card).then(if (typed) Modifier.border(2.dp, colors.accent, shape) else Modifier).heightIn(min = 52.dp).padding(start = 18.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(TickIcons.Search, contentDescription = null, tint = colors.muted, modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f).padding(horizontal = TickTheme.spacing.block, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
            FieldHint(label, typed, type.body)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.fillMaxWidth().focusProperties { canFocus = !underneath() }.semantics { contentDescription = label },
                textStyle = type.body.copy(color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                singleLine = true,
            )
        }
        if (typed) {
            val clear = stringResource(R.string.dp_clear)
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { onChange(TextFieldValue("")) }.semantics { contentDescription = clear }, contentAlignment = Alignment.Center) {
                Icon(TickIcons.Close, contentDescription = null, tint = colors.muted, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * What the search finds, each setting once: its name with the part that was found pointed out, and under it the group
 * it is in, with the word it was found by when the name does not say it ("Display · night"). A group itself says how it
 * stands. A tap opens the page at it.
 */
@Composable
private fun Results(query: String, sections: List<SettingsSection>, onOpen: (String, String?) -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val off = switchedOff()
    val entries = remember(sections, off, configuration) { SettingsSearch.entries(sections, off, context::getString, SettingsSearch.everyLanguage(context)) }
    val found = remember(entries, query) { SettingsSearch.find(query, entries) }
    val focus = LocalFocusManager.current
    if (found.isEmpty()) {
        Text(
            stringResource(R.string.nat_set_search_none),
            style = TickTheme.type.body,
            color = TickTheme.colors.muted,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = TickTheme.spacing.pad).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (SettingsGroup.Help in SettingsBlocks.groups(sections)) RowGroup {
            GroupRow(SettingsGroup.Help, sections) {
                focus.clearFocus()
                onOpen(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Help))
            }
        }
        return
    }
    RowGroup {
        for (hit in found) key(hit.entry.id) {
            val entry = hit.entry
            val look = SettingsBlocks.look(entry.group)
            val line = if (entry.section == null) groupLine(entry.group, sections) else SettingsLine.Says(stringResource(entry.under))
            val under = hit.because?.let { "${line.text} · $it" } ?: line.text
            OpenRow(
                title = entry.name,
                state = under,
                warning = under.takeIf { line.warning },
                icon = RowIcon.Circle(look.icon, look.tint),
                marked = pointedOut(entry.name, hit.marks),
            ) {
                focus.clearFocus()
                // A row that opens a screen of its own: that screen. Anything else opens where it stands.
                val screen = entry.section?.place as? SettingsPlace.Screen
                if (screen != null) onOpen(screen.dest, screen.arg) else onOpen(Dest.SETTINGS, entry.id)
            }
        }
    }
}

/** [name] with [marks] in the colour of a search hit. */
@Composable
private fun pointedOut(name: String, marks: List<IntRange>): AnnotatedString {
    val style = SpanStyle(background = TickTheme.colors.mark)
    return buildAnnotatedString {
        append(name)
        for (mark in marks) addStyle(style, mark.first, mark.last + 1)
    }
}

// ---------- the pages of the groups ----------

/**
 * The page [spot] leads to: a group with all its settings, its large switch on top or an ordinary one at the end, or the page of one section.
 *
 * @param title with its name above it (next to the start screen; on a phone the top bar has it).
 */
@Composable
private fun SpotPage(spot: SettingsSpot, sections: List<SettingsSection>, title: Boolean, modifier: Modifier = Modifier, onOpen: (String, String?) -> Unit) {
    val sp = TickTheme.spacing
    val scroll = rememberScrollState()
    val target = rememberSettingTarget(spot, scroll)
    CompositionLocalProvider(LocalSettingTarget provides target) {
        Column(modifier.verticalScroll(scroll).then(target.page).padding(horizontal = sp.page).padding(top = sp.pad, bottom = 32.dp)) {
            Column(Modifier.widthIn(max = PAGE_WIDTH), verticalArrangement = Arrangement.spacedBy(BOX_GAP)) {
                val section = spot.section?.takeIf { spot.page }
                if (title) {
                    Text(
                        stringResource(section?.title ?: SettingsBlocks.title(spot.group)),
                        style = TickTheme.type.heading,
                        color = TickTheme.colors.text,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                if (section != null) {
                    if (section.card) RowGroup { RowBox { SettingSpot(section.id) { section.content() } } } else section.content()
                } else {
                    for (other in sections) if (other.group == spot.group) other.pageNotice?.let { key(other.id) { it() } }
                    SettingsBlocks.top(spot.group, sections)?.let { SettingSpot(it.id) { it.content() } }
                    for (block in SettingsBlocks.blocks(spot.group, sections)) key(block.sections.first().id) { Block(block, onOpen) }
                    SettingsBlocks.foot(spot.group, sections)?.let { RowGroup { SettingSpot(it.id) { it.content() } } }
                }
            }
        }
    }
}

/** What stands under one heading, in its order: rows that follow each other share a box, and so do older blocks. */
@Composable
private fun Block(block: SettingsBlock, onOpen: (String, String?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad)) {
        block.title?.let { RowHeading(stringResource(it)) }
        for (run in runs(block.sections)) key(run.first().id) {
            when {
                run.first().place != SettingsPlace.Here -> RowGroup {
                    for (section in run) key(section.id) {
                        SettingSpot(section.id, arrangement = Arrangement.spacedBy(ROW_GAP)) { if (section.place == SettingsPlace.Rows) section.content() else SectionRow(section, onOpen) }
                    }
                }
                run.first().card -> RowGroup { RowBox { Settings(run) } }
                else -> for (section in run) key(section.id) { SettingSpot(section.id) { section.content() } }
            }
        }
    }
}

/** [sections] cut where the way they are drawn changes: rows, blocks in a box, and what draws its own boxes. */
private fun runs(sections: List<SettingsSection>): List<List<SettingsSection>> {
    fun kind(section: SettingsSection) = if (section.place != SettingsPlace.Here) 0 else if (section.card) 1 else 2
    val out = ArrayList<MutableList<SettingsSection>>()
    for (section in sections) if (out.isNotEmpty() && kind(out.last().first()) == kind(section)) out.last() += section else out += mutableListOf(section)
    return out
}

/** Older blocks in one box. Those that are saved on the account stand under "On all your devices", apart from what is of this phone. */
@Composable
private fun Settings(sections: List<SettingsSection>) {
    var every = false
    sections.forEachIndexed { at, section ->
        if (section.everyDevice != every) {
            if (at > 0) RowDivider()
            if (section.everyDevice) EveryDevice() else BlockText(stringResource(R.string.set_this_device), quiet = true)
        }
        every = section.everyDevice
        key(section.id) { SettingSpot(section.id) { section.content() } }
    }
}

/** What stands above the settings of the account: that they count everywhere, and why they cannot be changed now if so. */
@Composable
private fun EveryDevice() {
    val gate by LocalRepository.current.settings.gate.collectAsStateWithLifecycle(null)
    BlockText(stringResource(R.string.nat_display_account), quiet = true)
    // Without a connection, and on a Tick that does not let the app change them, each setting says so itself.
    if (gate == SettingsGate.NEEDS_LOGIN) LoginNote(rememberRelogin())
}

/** The row of a section that opens something: a page of its own, a screen, or what [SettingsPlace.Action] does. */
@Composable
private fun SectionRow(section: SettingsSection, onOpen: (String, String?) -> Unit) {
    val click: () -> Unit = when (val place = section.place) {
        is SettingsPlace.Screen -> ({ onOpen(place.dest, place.arg) })
        is SettingsPlace.Action -> place.run()
        else -> ({ onOpen(Dest.SETTINGS, section.id) })
    }
    OpenRow(
        title = stringResource(section.title),
        state = section.subtitle?.invoke(),
        icon = section.icon?.let(RowIcon::Plain),
        dot = stringResource(R.string.nat_news_new).takeIf { section.dot?.invoke() == true },
        onClick = click,
    )
}

/** The changes the server did not take: which task, why, and the two ways out. */
@Composable
private fun AsideCard(changes: List<AsideChange>, onRetry: (AsideChange) -> Unit, onDrop: (AsideChange) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(sp.gap)) {
        Text(
            text = stringResource(R.string.nat_aside_title),
            style = type.label,
            fontWeight = FontWeight.Bold,
            color = colors.danger,
            modifier = Modifier.padding(horizontal = sp.tight).semantics { heading() },
        )
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.card).padding(horizontal = sp.page, vertical = sp.block),
            verticalArrangement = Arrangement.spacedBy(sp.pad),
        ) {
            Text(stringResource(R.string.nat_aside_note), style = type.meta, color = colors.muted)
            for (change in changes) {
                // Without a reason of the server: the number of its answer.
                val reason = context.why(change.error) ?: change.status.toString()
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
