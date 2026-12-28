package nl.detussenpartij.tick.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import nl.detussenpartij.tick.core.design.CardRow
import nl.detussenpartij.tick.core.design.FieldHint
import nl.detussenpartij.tick.core.design.GroupHeading
import nl.detussenpartij.tick.core.design.LocalSettingTarget
import nl.detussenpartij.tick.core.design.RowCard
import nl.detussenpartij.tick.core.design.RowDivider
import nl.detussenpartij.tick.core.design.SettingSpot
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.feature.SettingsSection
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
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
 * Settings. On a phone the start screen ([arg] is null: the search field and the groups), or what [arg] names as a
 * screen of its own: a group, a setting (its group, opened at it) or the page of a section (see
 * [SettingsBlocks.find]); the top bar has its name and the way back. In a wide window both next to each other: the
 * start screen on the left, what is chosen on the right (Display to begin with), so going back leaves Settings.
 *
 * The screens draw what the sections say ([SettingsSection]) and know no feature by name.
 */
@Composable
internal fun SettingsScreen(arg: String? = null) {
    val nav = LocalNavigator.current
    val close = rememberClose()
    val sections = SettingsBlocks.all()

    // Between the menu and the third column of a tablet there is not always room for both.
    if (isWideWindow() && screenWidth() >= TWO_PANES) {
        var chosen by rememberSaveable(arg) { mutableStateOf(arg ?: SettingsBlocks.arg(SettingsGroup.Display)) }
        val spot = SettingsBlocks.find(chosen, sections) ?: SettingsSpot(SettingsGroup.Display)
        val open: (String, String?) -> Unit = { dest, to -> if (dest == Dest.SETTINGS && to != null) chosen = to else nav.open(dest, to) }
        // Back from the page of a section leads to its group, as on a phone.
        BackHandler(enabled = spot.page && chosen != arg) { chosen = SettingsBlocks.arg(spot.group) }
        Row(Modifier.fillMaxSize()) {
            StartPage(sections, selected = spot.group, modifier = Modifier.width(LIST_WIDTH).fillMaxHeight(), onOpen = open)
            Box(Modifier.width(1.dp).fillMaxHeight().background(TickTheme.colors.line))
            // Every screen keeps its own place on the page.
            key(chosen) { SpotPage(spot, sections, title = true, modifier = Modifier.weight(1f).fillMaxHeight(), onOpen = open) }
        }
    } else if (arg == null) {
        StartPage(sections, selected = null, modifier = Modifier.fillMaxSize(), onOpen = nav::open)
    } else {
        val spot = SettingsBlocks.find(arg, sections)
        // What its feature took along when it was switched off: back to where it was opened from.
        if (spot == null) LaunchedEffect(arg) { close() } else SpotPage(spot, sections, title = false, modifier = Modifier.fillMaxSize(), onOpen = nav::open)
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
 * The search field, what needs attention (changes that were not saved, what does not work and can be solved:
 * [SettingsSection.notice]) and a row per group with how it stands. While something is typed only what the search finds.
 *
 * @param onOpen opens a screen: the id of a destination and its argument.
 */
@Composable
private fun StartPage(sections: List<SettingsSection>, selected: SettingsGroup?, modifier: Modifier = Modifier, onOpen: (String, String?) -> Unit) {
    val sp = TickTheme.spacing
    val repo = LocalRepository.current
    // Not the scope of this screen: what is tried again or discarded is, also when the screen goes at once.
    val scope = LocalEditScope.current
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    var query by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val searching = query.text.isNotBlank()
    // Back first ends the search.
    BackHandler(enabled = query.text.isNotEmpty()) { query = TextFieldValue("") }
    Column(modifier) {
        SearchField(query, onChange = { query = it }, Modifier.padding(horizontal = sp.page).padding(top = sp.hair, bottom = sp.pad))
        // The results start at the top, and the groups are where they were when the search ends.
        key(searching) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = sp.page).padding(top = sp.gap, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(sp.page),
            ) {
                if (searching) {
                    Results(query.text, sections, onOpen)
                } else {
                    if (sync.aside.isNotEmpty()) {
                        AsideCard(sync.aside, onRetry = { scope.launch { repo.retryAside(it.seq) } }, onDrop = { scope.launch { repo.dropAside(it.seq) } })
                    }
                    for (section in sections) section.notice?.let { key(section.id) { it() } }
                    val groups = SettingsBlocks.groups(sections)
                    // What few people need stands apart, under the rest.
                    for (card in listOf(groups - SettingsGroup.Advanced, groups.filter { it == SettingsGroup.Advanced })) if (card.isNotEmpty()) RowCard {
                        card.forEachIndexed { at, group ->
                            if (at > 0) RowDivider()
                            key(group) { GroupRow(group, sections.filter { it.group == group }, selected == group) { onOpen(Dest.SETTINGS, SettingsBlocks.arg(group)) } }
                        }
                    }
                }
            }
        }
    }
}

/** How a group stands: what its sections say of themselves, and when none does what they are called. */
@Composable
internal fun groupLine(sections: List<SettingsSection>): String {
    val says = sections.mapNotNull { section -> key(section.id) { section.line?.invoke() } }.distinct()
    return says.ifEmpty { sections.take(3).map { stringResource(it.title) } }.joinToString(", ").replaceFirstChar { it.uppercase() }
}

@Composable
private fun GroupRow(group: SettingsGroup, sections: List<SettingsSection>, selected: Boolean, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    val new = sections.map { key(it.id) { it.dot?.invoke() == true } }.any { it }
    Row(
        modifier = Modifier.fillMaxWidth().background(if (selected) colors.sel else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick).semantics { this.selected = selected }
            .heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = sp.pad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(if (selected) colors.card else colors.sel), contentAlignment = Alignment.Center) {
            Icon(SettingsBlocks.icon(group), contentDescription = null, tint = colors.link, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(sp.hair)) {
            Text(stringResource(SettingsBlocks.title(group)), style = TickTheme.type.body, fontWeight = FontWeight.SemiBold, color = colors.text)
            Text(groupLine(sections), style = TickTheme.type.meta, color = colors.muted)
        }
        if (new) {
            val says = stringResource(R.string.nat_news_new)
            Box(Modifier.size(8.dp).clip(CircleShape).background(colors.accent).semantics { contentDescription = says })
        }
        Icon(TickIcons.Chevron, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
    }
}

// ---------- the search ----------

@Composable
private fun SearchField(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val shape = TickTheme.shapes.control
    val focus = LocalFocusManager.current
    val label = stringResource(R.string.nat_set_search)
    val underneath = LocalUnderneath.current
    val typed = value.text.isNotEmpty()
    Row(
        modifier = modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.dp, if (typed) colors.accent else colors.line, shape).heightIn(min = 48.dp).padding(start = 14.dp),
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

/** What the search finds: the setting, with the group it is in, or the switch of a feature that is off. A tap opens the screen at it. */
@Composable
private fun Results(query: String, sections: List<SettingsSection>, onOpen: (String, String?) -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val off = switchedOff()
    val entries = remember(sections, off, configuration) { SettingsSearch.entries(sections, off, context::getString, SettingsSearch.everyLanguage(context)) }
    val found = remember(entries, query) { SettingsSearch.find(query, entries) }
    if (found.isEmpty()) {
        Text(
            stringResource(R.string.nat_set_search_none),
            style = TickTheme.type.body,
            color = TickTheme.colors.muted,
            modifier = Modifier.padding(horizontal = TickTheme.spacing.tight).semantics { liveRegion = LiveRegionMode.Polite },
        )
        return
    }
    val focus = LocalFocusManager.current
    RowCard {
        found.forEachIndexed { at, entry ->
            if (at > 0) RowDivider()
            key(entry.id) {
                CardRow(
                    title = entry.name,
                    icon = SettingsBlocks.icon(entry.group),
                    subtitle = stringResource(entry.under),
                    onClick = {
                        focus.clearFocus()
                        // A row that opens a screen of its own: that screen. Anything else opens where it stands.
                        val screen = entry.section?.place as? SettingsPlace.Screen
                        if (screen != null) onOpen(screen.dest, screen.arg) else onOpen(Dest.SETTINGS, entry.id)
                    },
                )
            }
        }
    }
}

// ---------- the screens of the groups ----------

/**
 * The screen [spot] leads to: a group with all its settings, or the page of one section.
 *
 * @param title with its name above it (next to the start screen; on a phone the top bar has it).
 */
@Composable
private fun SpotPage(spot: SettingsSpot, sections: List<SettingsSection>, title: Boolean, modifier: Modifier = Modifier, onOpen: (String, String?) -> Unit) {
    val sp = TickTheme.spacing
    val scroll = rememberScrollState()
    val target = rememberSettingTarget(spot, scroll)
    CompositionLocalProvider(LocalSettingTarget provides target) {
        Column(modifier.verticalScroll(scroll).then(target.page).padding(horizontal = sp.page).padding(top = sp.hair, bottom = 32.dp)) {
            Column(Modifier.widthIn(max = PAGE_WIDTH), verticalArrangement = Arrangement.spacedBy(sp.page)) {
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
                    if (section.card) SettingsCard { SettingSpot(section.id) { section.content() } } else section.content()
                } else {
                    for (block in SettingsBlocks.blocks(spot.group, sections)) key(block.sections.first().id) { Block(block, onOpen) }
                }
            }
        }
    }
}

/** What stands under one heading: the settings themselves in a card, the rows that open something in another. */
@Composable
private fun Block(block: SettingsBlock, onOpen: (String, String?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap)) {
        block.title?.let { GroupHeading(stringResource(it)) }
        val (here, rows) = block.sections.partition { it.place == SettingsPlace.Here }
        val (cards, bare) = here.partition { it.card }
        if (cards.isNotEmpty()) SettingsCard { Settings(cards) }
        for (section in bare) key(section.id) { SettingSpot(section.id) { section.content() } }
        if (rows.isNotEmpty()) RowCard {
            rows.forEachIndexed { at, section ->
                if (at > 0) RowDivider()
                key(section.id) { SettingSpot(section.id) { SectionRow(section, onOpen) } }
            }
        }
    }
}

/** Sections in one card. Those that are saved on the account stand under "On all your devices", apart from what is of this phone. */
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

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.card
    Column(
        modifier = Modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.dp, colors.line, shape).padding(horizontal = 14.dp, vertical = TickTheme.spacing.block),
        verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.block),
        content = content,
    )
}

@Composable
private fun SectionRow(section: SettingsSection, onOpen: (String, String?) -> Unit) {
    val click: () -> Unit = when (val place = section.place) {
        is SettingsPlace.Screen -> ({ onOpen(place.dest, place.arg) })
        is SettingsPlace.Action -> place.run()
        SettingsPlace.Page, SettingsPlace.Here -> ({ onOpen(Dest.SETTINGS, section.id) })
    }
    CardRow(
        title = stringResource(section.title),
        icon = section.icon ?: TickIcons.Settings,
        subtitle = section.subtitle?.invoke(),
        mark = stringResource(R.string.nat_news_new).takeIf { section.dot?.invoke() == true },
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
            modifier = Modifier.fillMaxWidth().clip(TickTheme.shapes.card).background(colors.fill).padding(sp.block),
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
