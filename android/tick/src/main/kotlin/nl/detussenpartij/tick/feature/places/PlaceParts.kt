package nl.detussenpartij.tick.feature.places

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.BoxButton
import nl.detussenpartij.tick.core.design.BoxKind
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.places.Found
import nl.detussenpartij.tick.core.places.PlaceMapControl
import nl.detussenpartij.tick.core.places.PlaceMapPhase
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.taskedit.StepColors

/** The map of a place screen. */
internal sealed interface MapPart {
    /** There is none, and it is not known yet why (a moment, or until the Tick answered): not a word about it. */
    data object None : MapPart

    /** The app has none on this Tick, whatever the person does. */
    data object Never : MapPart

    /** It is there after logging in again ([login]). */
    class Login(val login: () -> Unit) : MapPart

    /** It is on the screen, or on its way. */
    class Shown(val control: PlaceMapControl, val draw: @Composable (PlaceMapControl, Modifier) -> Unit) : MapPart

    /** It did not come: no connection, or something went wrong. The rest of the screen works without it. */
    class Gone(val offline: Boolean, val retry: () -> Unit) : MapPart
}

/** What the search field and the map ask for. */
internal interface PlaceFrameEvents {
    fun query(value: TextFieldValue)
    fun find()
    fun found(place: Found)
    fun here()
}

/**
 * A screen with a map, as `.mapscreen` in style.css: the search on top, the map with "My location" on it, and under it
 * a panel with [body], that scrolls, and [foot], that does not. In a wide window (also a phone on its side) the map
 * stands on the left and all the rest on the right. Without a map the panel has the whole screen, with [title] and
 * [spot], the place in hand, in words.
 */
@Composable
internal fun PlaceFrame(
    title: String,
    map: MapPart,
    query: TextFieldValue,
    search: SearchView,
    spot: Spot?,
    locating: Boolean,
    on: PlaceFrameEvents,
    modifier: Modifier = Modifier,
    foot: @Composable ColumnScope.() -> Unit,
    body: @Composable ColumnScope.() -> Unit,
) {
    val colors = TickTheme.colors
    // The keyboard of the screen below goes away.
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { keyboard?.hide() }
    val shown = map as? MapPart.Shown
    // The height goes by the window, not by the room that is left: a keyboard that comes up must not move the field that
    // is typed in to another place. The width is that of the room it gets (below): in a panel there is none beside the map.
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val lying = window.width > window.height
    val low = with(density) { window.height.toDp() } < LOW || largeText()

    @Composable
    fun Panel(modifier: Modifier) {
        val scroll = rememberScrollState()
        Column(modifier.background(colors.card)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(horizontal = 12.dp, vertical = 10.dp),
                // What can be tapped has room around it already.
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (map !is MapPart.Shown) NoMap(title, map, spot, locating, on::here)
                body()
                if (low) Column { foot() }
            }
            if (!low) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) { foot() }
            }
        }
    }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            // What lies under it hears nothing of a tap next to a button.
            .pointerInput(Unit) { detectTapGestures { } }
            .background(colors.bg)
            .safeDrawingPadding()
            .semantics { paneTitle = title },
    ) {
        if (lying && maxWidth >= SIDE_BY_SIDE && shown != null) {
            Row(Modifier.fillMaxSize()) {
                MapView(shown, spot, locating, on::here, Modifier.weight(1f).fillMaxHeight())
                Box(Modifier.width(1.dp).fillMaxHeight().background(colors.line))
                Column(Modifier.width(360.dp).fillMaxHeight().background(colors.card)) {
                    SearchBar(query, search, on)
                    Panel(Modifier.weight(1f).fillMaxWidth())
                }
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val room = maxHeight
                Column(Modifier.fillMaxSize()) {
                    SearchBar(query, search, on)
                    if (shown != null) {
                        MapView(shown, spot, locating, on::here, Modifier.weight(1f).fillMaxWidth())
                        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                        Panel(Modifier.fillMaxWidth().heightIn(max = maxOf(room * 0.55f, minOf(PANEL, room - MAP_LEAST))))
                    } else {
                        Panel(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }
}

/** From this width of its own on, in a window wider than it is high, the map stands next to the panel. */
private val SIDE_BY_SIDE = 640.dp

/** So high may the panel be on a phone that is not tall: down to the radius it all fits. */
private val PANEL = 440.dp

/** What the search bar and the map keep of it then. */
private val MAP_LEAST = 224.dp

/** In a window lower than this the buttons scroll along with the rest of the panel, or nothing would be left of it. */
private val LOW = 700.dp

@Composable
private fun SearchBar(query: TextFieldValue, search: SearchView, on: PlaceFrameEvents) {
    val colors = TickTheme.colors
    Column {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TickField(
                value = query,
                onValueChange = on::query,
                label = stringResource(R.string.map_search_label),
                hint = stringResource(R.string.map_search_placeholder),
                maxLength = 200,
                action = ImeAction.Search,
                onDone = on::find,
                modifier = Modifier.weight(1f),
            )
            BoxButton(stringResource(R.string.map_search_button), on::find, kind = BoxKind.Primary)
        }
        SearchList(search, on::found)
    }
}

/** The map itself, with "My location" on it (`.myloc`). */
@Composable
private fun MapView(map: MapPart.Shown, spot: Spot?, locating: Boolean, onHere: () -> Unit, modifier: Modifier) {
    val colors = TickTheme.colors
    val says = spot?.name
    // What the map shows, said to who cannot see it: the place that is in hand.
    Box(modifier.semantics {
        liveRegion = LiveRegionMode.Polite
        if (says != null) contentDescription = says
    }) {
        key(map.control) { map.draw(map.control, Modifier.fillMaxSize()) }
        if (map.control.phase == PlaceMapPhase.SHOWN) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 20.dp).heightIn(min = 48.dp).clickable(enabled = !locating, role = Role.Button, onClick = onHere),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.shadow(3.dp, TickTheme.shapes.pill).background(colors.card, TickTheme.shapes.pill).border(1.dp, colors.line, TickTheme.shapes.pill).heightIn(min = 40.dp).padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HereMark()
                    Text(stringResource(if (locating) R.string.nat_quick_place_locating else R.string.map_my_location), style = TickTheme.type.label, color = colors.text)
                }
            }
        }
    }
}

/** The two circles of "My location" (the sign ◎ in the web app). */
@Composable
private fun HereMark() {
    val ink = TickTheme.colors.text
    Box(Modifier.size(14.dp).border(BorderStroke(1.5.dp, ink), CircleShape), contentAlignment = Alignment.Center) {
        Box(Modifier.size(6.dp).border(BorderStroke(1.5.dp, ink), CircleShape))
    }
}

/** What stands where the map would be: that it is not there and what still works, and the place in hand in words. */
@Composable
private fun NoMap(title: String, map: MapPart, spot: Spot?, locating: Boolean, onHere: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val texts = PlaceTexts.remember()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = type.heading, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.semantics { heading() })
        val why = when (map) {
            MapPart.None, is MapPart.Shown -> null
            MapPart.Never -> R.string.nat_place_map_never
            is MapPart.Login -> R.string.nat_place_map_login
            is MapPart.Gone -> if (map.offline) R.string.nat_place_map_offline else R.string.nat_place_map_failed
        }
        if (why != null) {
            Text(
                stringResource(why),
                style = type.label,
                color = colors.muted,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (map is MapPart.Gone) BoxButton(stringResource(R.string.render_retry), map.retry)
        if (map is MapPart.Login) BoxButton(stringResource(R.string.nat_web_relogin_button), map.login)
        if (spot != null) {
            Row(
                Modifier.fillMaxWidth().clip(TickTheme.shapes.control).background(StepColors.place.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(TickIcons.Place, contentDescription = null, tint = StepColors.place, modifier = Modifier.size(20.dp))
                Text(
                    spot.name,
                    style = type.body,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                )
                Text(texts.radius(spot.radius), style = type.meta, color = colors.muted)
            }
        }
        BoxButton(stringResource(if (locating) R.string.nat_quick_place_locating else R.string.map_my_location), onHere, enabled = !locating, icon = TickIcons.Place)
    }
}

/** What the search found, or why there is no list: calm sentences, never an empty hole. */
@Composable
private fun SearchList(search: SearchView, onFound: (Found) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    @Composable
    fun Say(text: String, bad: Boolean = false) {
        Text(text, style = type.label, color = if (bad) colors.danger else colors.muted, modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
    }
    when (search) {
        SearchView.Idle -> Unit
        SearchView.Searching -> Say(stringResource(R.string.nat_quick_place_searching))
        // No connection is nobody's mistake: said calmly. Red is for what the server refused.
        SearchView.Offline -> Say(stringResource(R.string.map_search_offline))
        is SearchView.Failed -> Say(search.message ?: stringResource(R.string.map_something_wrong), bad = true)
        is SearchView.Results -> if (search.places.isEmpty()) {
            Say(stringResource(R.string.nat_quick_place_nothing_found, search.query))
        } else {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (place in search.places) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(TickTheme.shapes.control)
                            .background(colors.card)
                            .border(1.dp, colors.line, TickTheme.shapes.control)
                            .clickable(role = Role.Button) { onFound(place) }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(PlaceRules.shortName(place.name), style = type.label, fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(place.name, style = type.small, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** A part of the panel under its small heading (`.mapsec`), with [value] at the end of that line. */
@Composable
internal fun PlacePart(title: String, value: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = TickTheme.type.small, fontWeight = FontWeight.SemiBold, color = TickTheme.colors.muted, modifier = Modifier.weight(1f).semantics { heading() })
            if (value != null) Text(value, style = TickTheme.type.label, fontWeight = FontWeight.Bold, color = TickTheme.colors.text)
        }
        content()
    }
}

/** A quiet sentence in the panel (`.mapnote`). */
@Composable
internal fun PlaceNote(text: String, warn: Boolean = false) {
    Text(text, style = TickTheme.type.small, color = if (warn) TickTheme.colors.danger else TickTheme.colors.muted)
}

/** The radius: how far around the place, on a line to slide. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RadiusPart(radius: Int, exitHint: Boolean, onRadius: (Float) -> Unit) {
    val colors = TickTheme.colors
    val name = stringResource(R.string.map_radius)
    val now = PlaceTexts.remember().radius(radius)
    PlacePart(name, now) {
        Slider(
            value = radius.toFloat(),
            onValueChange = onRadius,
            valueRange = PlaceRules.RADIUS_MIN.toFloat()..PlaceRules.RADIUS_MAX.toFloat(),
            steps = (PlaceRules.RADIUS_MAX - PlaceRules.RADIUS_MIN) / PlaceRules.RADIUS_STEP - 1,
            // As the web app's own slider: a thin line and a round knob, without a dot for every 50 m.
            thumb = { Box(Modifier.size(18.dp).background(colors.accent, CircleShape)) },
            track = { state ->
                val from = state.valueRange.start
                val part = ((state.value - from) / (state.valueRange.endInclusive - from)).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(colors.line)) {
                    Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(colors.accent))
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                contentDescription = name
                stateDescription = now
            },
        )
        PlaceNote(stringResource(if (exitHint) R.string.map_radius_exit_hint else R.string.map_radius_enter_hint))
    }
}

/** On arrival or on leaving: two halves of one button (`.seg`), the chosen one filled. */
@Composable
internal fun WhenChoice(exit: Boolean, onExit: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup()) {
        Half(stringResource(R.string.map_on_arrive), !exit, startShape(8), Modifier.weight(1f)) { onExit(false) }
        Half(stringResource(R.string.map_on_leave), exit, endShape(8), Modifier.weight(1f)) { onExit(true) }
    }
}

@Composable
private fun Half(label: String, selected: Boolean, shape: Shape, modifier: Modifier, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Box(modifier.heightIn(min = 48.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(if (selected) colors.accent else colors.fill)
                .border(1.dp, if (selected) colors.accent else colors.line, shape)
                .heightIn(min = 40.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = TickTheme.type.label, fontWeight = FontWeight.Medium, color = if (selected) colors.accentText else colors.text)
        }
    }
}

/** Places next to each other on one line that slides (`.chips.favs`). */
@Composable
internal fun PlaceChips(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

/**
 * A place to tap (`.fav` in style.css): a favourite, a recent place, one of the task's other places. The one in hand is
 * filled. With [onEnd] it has a second, small button at its end (change, take away).
 */
@Composable
internal fun PlaceChip(label: String, onClick: () -> Unit, selected: Boolean = false, end: ImageVector? = null, endLabel: String? = null, onEnd: (() -> Unit)? = null) {
    val colors = TickTheme.colors
    val both = end != null && onEnd != null
    val edge = if (selected) colors.accent else colors.line
    val shape = if (both) startShape(50, percent = true) else TickTheme.shapes.pill
    Row {
        Box(Modifier.heightIn(min = 48.dp).selectable(selected = selected, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
            Box(
                Modifier.clip(shape).background(if (selected) colors.accent else colors.card).border(1.dp, edge, shape).heightIn(min = 34.dp).widthIn(min = 40.dp, max = 260.dp).padding(horizontal = 12.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = TickTheme.type.label, color = if (selected) colors.accentText else colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (both) {
            val tail = endShape(50, percent = true)
            Box(
                Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Button, onClick = onEnd).semantics { if (endLabel != null) contentDescription = endLabel },
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.clip(tail).background(colors.card).border(1.dp, edge, tail).height(chipHeight()).width(38.dp), contentAlignment = Alignment.Center) {
                    Icon(end, contentDescription = null, tint = colors.muted, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

// The part with the name grows with the text; its second button is as high.
@Composable
private fun chipHeight(): Dp = with(LocalDensity.current) {
    val label = TickTheme.type.label
    // With large text the line height is a factor of the letters.
    val line = if (label.lineHeight.isSp) label.lineHeight.toDp() else label.fontSize.toDp() * label.lineHeight.value
    (line + 8.dp).coerceAtLeast(34.dp)
}

private fun startShape(size: Int, percent: Boolean = false): RoundedCornerShape = corner(size, percent).let { RoundedCornerShape(topStart = it, bottomStart = it, topEnd = CornerSize(0.dp), bottomEnd = CornerSize(0.dp)) }

private fun endShape(size: Int, percent: Boolean = false): RoundedCornerShape = corner(size, percent).let { RoundedCornerShape(topStart = CornerSize(0.dp), bottomStart = CornerSize(0.dp), topEnd = it, bottomEnd = it) }

private fun corner(size: Int, percent: Boolean) = if (percent) CornerSize(size) else CornerSize(size.dp)
