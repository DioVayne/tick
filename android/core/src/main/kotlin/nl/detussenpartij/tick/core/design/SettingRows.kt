package nl.detussenpartij.tick.core.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/*
 * What every page of Settings is made of. One row is one subject: a title, and under it in one line how it stands
 * now. There are three kinds of rows and no more:
 *
 *   OpenRow     a tap opens something (a page, a window)
 *   SwitchRow   a tap anywhere turns it on or off
 *   SplitRow    a tap on the words opens, the switch behind the thin line turns it on or off
 *
 * and three that are made of them: ChoiceRow (an OpenRow with the window to choose in), FactRow (only tells something)
 * and LargeSwitch (the switch of a whole page, on top of it). Rows stand in a RowGroup, which draws the box around
 * them; a RowHeading may stand above it and an InfoLine under the last one. What must not be overlooked is in the
 * colour of a warning, always with words that say what is wrong: the second line of a row (warning), a WarningCard on
 * top of a page (one thing with its button), or a WarningGroup of WarningRows (several, a button each). A page puts
 * BOX_GAP between its boxes:
 *
 *   RowHeading(stringResource(R.string.reminders_channel))
 *   RowGroup {
 *       SplitRow("Overdue tasks", "Every day at 09:00", on, onOpen = { … }, onChange = { … })
 *       ChoiceRow("Text size", options, chosen, close = "Cancel") { … }
 *   }
 *   InfoLine("This counts on all your devices.")
 *
 * A row that lies in a SettingSpot shows by itself that the search pointed at it.
 */

/** Between two boxes of a page, and between the last box and an [InfoLine]. */
val BOX_GAP = 12.dp

/** Between two rows in one [RowGroup]. */
val ROW_GAP = 2.dp

private val ROW_HEIGHT = 64.dp
private val ROW_INSET = 16.dp
private val OUTER = RoundedCornerShape(20.dp)
private val INNER = RoundedCornerShape(4.dp)

/** The colour of the circle behind an icon on the start screen of Settings: which subjects belong together. */
enum class RowTint { Blue, Green, Amber, Grey }

/** What stands in front of a row. */
@Immutable
sealed interface RowIcon {
    /** On the start screen: the icon in a circle of its [tint]. */
    data class Circle(val icon: ImageVector, val tint: RowTint) : RowIcon

    /** On a page: the icon by itself. */
    data class Plain(val icon: ImageVector) : RowIcon

    /** The first letter of a name, on the accent colour. */
    data class Letter(val name: String) : RowIcon
}

/** What Settings paints behind its boxes; on a background photo the surface that is there already. */
val TickTheme.settingsPage: Color
    @Composable @ReadOnlyComposable get() = if (LocalBackdrop.current != null) Color.Transparent else if (colors.isDark) colors.side else colors.fill

/** A quiet surface inside a box: behind the buttons of a choice, behind an example. */
val TickTheme.rowInset: Color
    @Composable @ReadOnlyComposable get() = if (colors.isDark) colors.side else colors.fill

/** The box around rows: round on the outside, and every row its own surface with [ROW_GAP] between them. */
@Composable
fun RowGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(OUTER), verticalArrangement = Arrangement.spacedBy(ROW_GAP), content = content)
}

/** A box for what is no row (an example, the choice between three buttons, an older block): the same surface, with room inside. */
@Composable
fun RowBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(INNER).background(TickTheme.colors.card).padding(horizontal = ROW_INSET, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** The heading above a [RowGroup]; it starts where the words of the rows start. */
@Composable
fun RowHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = TickTheme.type.label,
        fontWeight = FontWeight.Medium,
        color = TickTheme.colors.muted,
        modifier = modifier.padding(start = ROW_INSET, end = ROW_INSET, top = 4.dp).headingOnPhoto().semantics { heading() },
    )
}

/** The explanation at the foot of a page: at most two sentences, also for what a setting counts for. */
@Composable
fun InfoLine(text: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = ROW_INSET, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(TickIcons.Info, contentDescription = null, tint = TickTheme.colors.muted, modifier = Modifier.size(20.dp))
        Text(text, style = TickTheme.type.meta, color = TickTheme.colors.muted, modifier = Modifier.weight(1f))
    }
}

/**
 * A row that opens something when it is tapped.
 *
 * @param state how it stands now, one line; a description only when there is no state. Null: no second line. An empty
 *   text keeps the room of the line while the phone does not know it yet, so nothing moves when it does.
 * @param warning what is wrong ("Your phone does not allow them"), in the colour of a warning, instead of [state].
 * @param marked the title with the part the search found in it pointed out; it is read as [title].
 * @param selected what it opens stands beside it (a wide window).
 * @param dot what a dot at the end means for a screen reader ("New"); null: no dot.
 * @param danger the title in red, for what cannot be taken back.
 * @param action a tap does something here and now ("Add place", "Refresh now"): the title and its icon in the colour of a link.
 * @param enabled false: it rests (no connection); [state] then says why.
 * @param live the second line is read out when it changes: the answer to a tap on the row itself.
 * @param both [state] stays there above the [warning].
 */
@Composable
fun OpenRow(
    title: String,
    state: String? = null,
    icon: RowIcon? = null,
    warning: String? = null,
    marked: AnnotatedString? = null,
    selected: Boolean = false,
    dot: String? = null,
    danger: Boolean = false,
    action: Boolean = false,
    enabled: Boolean = true,
    live: Boolean = false,
    both: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.surface(selected).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { this.selected = selected }.inside(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowFront(icon, enabled, action)
        RowWords(marked ?: AnnotatedString(title), state, enabled = enabled, danger = danger, warning = warning, action = action, chosen = selected || lit(), both = both, live = live)
        if (dot != null) Box(Modifier.padding(start = 12.dp).size(8.dp).clip(CircleShape).background(TickTheme.colors.accent).semantics { contentDescription = dot })
    }
}

/**
 * A row that only tells something (who is logged in): nothing happens on a tap, and it is read as one line.
 *
 * @param warning what is not in order, in the colour of a warning, under [state].
 * @param live read out when it changes.
 */
@Composable
fun FactRow(title: String, state: String? = null, icon: RowIcon? = null, warning: String? = null, live: Boolean = false) {
    Row(Modifier.surface().semantics(mergeDescendants = true) { }.inside(), verticalAlignment = Alignment.CenterVertically) {
        RowFront(icon, true)
        RowWords(AnnotatedString(title), state, warning = warning, both = true, live = live)
    }
}

/**
 * A row with a switch; a tap anywhere on it turns it on or off.
 *
 * @param warning why it does not work now ("Still needed: location"), in the colour of a warning, instead of [state].
 */
@Composable
fun SwitchRow(title: String, on: Boolean, state: String? = null, icon: RowIcon? = null, warning: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.surface().toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange).inside(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowFront(icon, enabled)
        RowWords(AnnotatedString(title), state, enabled = enabled, warning = warning)
        TickSwitch(on, Modifier.padding(start = 12.dp), enabled)
    }
}

/**
 * A row with two targets: a tap on the words opens ([onOpen]) and changes nothing, the switch behind the thin line
 * turns it on or off and opens nothing. A screen reader hears both, the switch by the name of the row.
 *
 * @param opens what a tap on the words opens, for a screen reader ("opens Notifications"); null: only the words.
 * @param enabled false: both rest; [state] then says why.
 * @param switchEnabled false: only the switch rests (it cannot be changed now), the words still open.
 */
@Composable
fun SplitRow(
    title: String,
    state: String?,
    on: Boolean,
    onOpen: () -> Unit,
    icon: RowIcon? = null,
    warning: String? = null,
    enabled: Boolean = true,
    opens: String? = null,
    switchEnabled: Boolean = enabled,
    onChange: (Boolean) -> Unit,
) {
    Row(Modifier.surface().height(IntrinsicSize.Min).heightIn(min = ROW_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clickable(enabled = enabled, role = Role.Button, onClickLabel = opens, onClick = onOpen).padding(start = ROW_INSET, end = 12.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowFront(icon, enabled)
            RowWords(AnnotatedString(title), state, enabled = enabled, warning = warning)
        }
        Box(Modifier.width(1.dp).height(32.dp).background(mix(TickTheme.colors.line, TickTheme.colors.muted, 0.2f)))
        Box(
            Modifier.fillMaxHeight().widthIn(min = 64.dp).toggleable(value = on, enabled = switchEnabled, role = Role.Switch, onValueChange = onChange)
                .semantics { contentDescription = title }.padding(start = 14.dp, end = ROW_INSET),
            contentAlignment = Alignment.Center,
        ) { TickSwitch(on, enabled = switchEnabled) }
    }
}

/**
 * A row for a choice between a few words: its second line is the word that is chosen, a tap opens a window with all of
 * them. A tap on a word chooses it and closes the window.
 *
 * @param note an extra line in the window under its title.
 * @param close the word on the button that closes the window without a choice ("Cancel").
 * @param below what else stands in the window under the words ("Try it").
 */
@Composable
fun <T> ChoiceRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    close: String,
    icon: RowIcon? = null,
    enabled: Boolean = true,
    state: String? = options.firstOrNull { it.first == selected }?.second,
    note: String? = null,
    below: (@Composable () -> Unit)? = null,
    onSelect: (T) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    OpenRow(title, state, icon, enabled = enabled) { open = true }
    if (open) ChoiceWindow(title, options, selected, close, note, below, onDismiss = { open = false }) {
        open = false
        onSelect(it)
    }
}

/** The window of a [ChoiceRow] by itself, for a row that opens it in another way (a [SplitRow]). */
@Composable
fun <T> ChoiceWindow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    close: String,
    note: String? = null,
    below: (@Composable () -> Unit)? = null,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    TickDialog(onDismiss = onDismiss, title = title, text = note) {
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            for ((value, name) in options) Row(
                modifier = Modifier.fillMaxWidth().clip(INNER).selectable(selected = value == selected, role = Role.RadioButton, onClick = { onSelect(value) }).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                RadioButton(
                    selected = value == selected,
                    onClick = null,
                    colors = RadioButtonDefaults.colors(selectedColor = TickTheme.colors.accent, unselectedColor = TickTheme.colors.muted),
                )
                Text(name, style = TickTheme.type.body, color = TickTheme.colors.text, modifier = Modifier.weight(1f))
            }
        }
        below?.invoke()
        DialogButton(close, kind = ButtonKind.Ghost, onClick = onDismiss)
    }
}

/**
 * The switch of a whole page, on top of it: everything under it is about what this turns on.
 *
 * @param warning why it is off although it was turned on ("Still needed: location").
 * @param state what being off, or on, means ("Off. You get no notification at your places."), when that has to be said.
 * @param enabled false: it cannot be changed now; [state] then says why.
 */
@Composable
fun LargeSwitch(title: String, on: Boolean, warning: String? = null, state: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val colors = TickTheme.colors
    val shape = RoundedCornerShape(28.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (lit()) colors.sel else mix(colors.card, colors.accent, if (colors.isDark) 0.14f else 0.16f))
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 72.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowWords(AnnotatedString(title), state, enabled = enabled, warning = warning)
        TickSwitch(on, Modifier.padding(start = 12.dp), enabled)
    }
}

/** A button of a [WarningRow]: its [text], and whether it leaves Tick ([outside]: a small arrow, "Open phone settings"). */
class RowButton(val text: String, val outside: Boolean = false, val onClick: () -> Unit)

/**
 * What must not be overlooked on top of a page: something does not work, and one tap on [button] solves it. It is a
 * [WarningGroup] with one [WarningRow]; the parameters are those of the row.
 */
@Composable
fun WarningCard(icon: ImageVector, title: String, text: String, button: RowButton, modifier: Modifier = Modifier, other: RowButton? = null) =
    WarningGroup(modifier) { Warning(icon, title, text, button, filled = true, about = title, other = other, heading = true) }

/**
 * Several things that must not be overlooked together, a [WarningRow] each, the worst first; another row (an [OpenRow]
 * to the rest) may follow. Draw it only while there is something in it.
 */
@Composable
fun WarningGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = RowGroup(modifier, content)

/**
 * One thing that does not work, in a [WarningGroup]. Only its buttons can be tapped.
 *
 * @param title what goes wrong ("You get no notifications"); [text] what to do about it, or what the person misses.
 * @param filled the button on the accent colour: for the first row of a group, the others are quiet.
 * @param about what a screen reader says after the word on the button ("Allow, notifications").
 * @param other a second button without a surface ("Leave it"). Only where not solving it is a real choice.
 */
@Composable
fun WarningRow(icon: ImageVector, title: String, text: String, button: RowButton, filled: Boolean = true, about: String = title, other: RowButton? = null) =
    Warning(icon, title, text, button, filled, about, other, heading = false)

/** @param heading a screen reader can jump to it: a card stands alone, a group has a [RowHeading] above it. */
@Composable
private fun Warning(icon: ImageVector, title: String, text: String, button: RowButton, filled: Boolean, about: String, other: RowButton?, heading: Boolean) {
    val colors = TickTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(INNER).background(colors.warning).padding(start = ROW_INSET, end = ROW_INSET, top = 14.dp, bottom = 8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.bell, modifier = Modifier.padding(end = 14.dp).size(22.dp))
        Column(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { if (heading) heading() }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = TickTheme.type.body, fontWeight = FontWeight.Medium, color = colors.text)
                Text(text, style = TickTheme.type.meta, color = colors.text)
            }
            FlowRow(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(button, if (filled) PillLook.Filled else PillLook.White, about)
                if (other != null) PillButton(other, PillLook.Bare, about)
            }
        }
    }
}

/** How a [PillButton] looks: on the accent colour, white, or only its words. */
enum class PillLook { Filled, White, Bare }

/**
 * A round button of 40 dp high that can be tapped over 48 dp, with a small arrow when it leaves Tick ([RowButton.outside]).
 *
 * @param about what a screen reader says after its words; null: only the words.
 */
@Composable
fun PillButton(button: RowButton, look: PillLook = PillLook.Filled, about: String? = null, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val ink = when (look) {
        PillLook.Filled -> colors.accentText
        PillLook.White -> colors.link
        PillLook.Bare -> colors.text
    }
    val surface = when (look) {
        PillLook.Filled -> colors.accent
        PillLook.White -> colors.card
        PillLook.Bare -> Color.Transparent
    }
    Box(
        modifier.clip(CircleShape).clickable(role = Role.Button, onClick = button.onClick).semantics { if (about != null) contentDescription = "${button.text}, $about" }.heightIn(min = 48.dp).widthIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.padding(vertical = 4.dp).clip(CircleShape).background(surface).heightIn(min = 40.dp).padding(horizontal = if (look == PillLook.Bare) 10.dp else 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(button.text, style = TickTheme.type.label, fontWeight = FontWeight.Medium, color = ink, modifier = Modifier.weight(1f, fill = false))
            if (button.outside) Icon(TickIcons.Outside, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * The switch itself; what it is for and the tap belong to the row around it. On is the accent colour with a check
 * mark, off an outline with a small dot: never the colour alone.
 */
@Composable
fun TickSwitch(on: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = TickTheme.colors
    val at by animateFloatAsState(if (on) 1f else 0f, label = "switch")
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.5f)
            .size(52.dp, 32.dp)
            .clip(CircleShape)
            .background(if (on) colors.accent else colors.sel)
            .then(if (on) Modifier else Modifier.border(2.dp, colors.muted, CircleShape)),
        contentAlignment = Alignment.CenterStart,
    ) {
        val thumb = 16.dp + 8.dp * at
        // The middle of the thumb goes from 16 to 36 dp.
        Box(Modifier.offset(x = 16.dp + 20.dp * at - thumb / 2).size(thumb).clip(CircleShape).background(if (on) colors.accentText else colors.muted), contentAlignment = Alignment.Center) {
            if (on) Icon(TickIcons.Check, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
        }
    }
}

// ---------- the parts of a row ----------

/** Does the search of Settings point at the setting this is drawn in? */
@Composable
private fun lit(): Boolean {
    val target = LocalSettingTarget.current ?: return false
    return LocalSpot.current.any(target::lit)
}

@Composable
private fun Modifier.surface(selected: Boolean = false): Modifier =
    fillMaxWidth().clip(INNER).background(if (selected || lit()) TickTheme.colors.chosenRow else TickTheme.colors.card)

/** The row whose page stands beside it, and the one the search points at: a tint of the accent, clearly another one than the rows around it. */
internal val TickColors.chosenRow: Color get() = mix(card, accent, if (isDark) 0.24f else 0.22f)

/** The small letters on [chosenRow]: closer to [TickColors.text] than elsewhere, for a contrast of at least 4.5 in every colour theme. */
internal fun TickColors.onChosenRow(color: Color): Color = mix(color, text, 0.4f)

private fun Modifier.inside(): Modifier = heightIn(min = ROW_HEIGHT).padding(horizontal = ROW_INSET, vertical = 9.dp)

@Composable
private fun RowScope.RowWords(
    title: AnnotatedString,
    state: String?,
    enabled: Boolean = true,
    danger: Boolean = false,
    warning: String? = null,
    action: Boolean = false,
    /** The row has the colour of [chosenRow]. */
    chosen: Boolean = lit(),
    /** The state stays there above a warning. */
    both: Boolean = false,
    live: Boolean = false,
) {
    val colors = TickTheme.colors
    fun ink(color: Color) = if (chosen) colors.onChosenRow(color) else color
    Column(Modifier.weight(1f).then(if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = TickTheme.type.body, fontWeight = FontWeight.Medium, color = if (!enabled) ink(colors.muted) else if (danger) ink(colors.danger) else if (action) ink(colors.link) else colors.text, modifier = Modifier.fillMaxWidth())
        if (state != null && (both || warning == null)) Text(state, style = TickTheme.type.meta, color = ink(colors.muted))
        if (warning != null) Text(warning, style = TickTheme.type.meta, color = ink(colors.bell))
    }
}

@Composable
private fun RowFront(icon: RowIcon?, enabled: Boolean, action: Boolean = false) {
    val colors = TickTheme.colors
    val dark = colors.isDark
    when (icon) {
        null -> return
        is RowIcon.Plain -> Icon(icon.icon, contentDescription = null, tint = if (action && enabled) colors.link else colors.muted, modifier = Modifier.padding(end = 14.dp).size(22.dp))
        is RowIcon.Circle -> {
            val (back, tint) = when (icon.tint) {
                RowTint.Blue -> mix(colors.card, colors.accent, if (dark) 0.24f else 0.13f) to colors.link
                RowTint.Green -> mix(colors.card, colors.ok, if (dark) 0.22f else 0.13f) to colors.ok
                RowTint.Amber -> mix(colors.card, colors.bell, if (dark) 0.20f else 0.13f) to colors.bell
                RowTint.Grey -> (if (dark) mix(colors.card, colors.text, 0.10f) else colors.sel) to colors.muted
            }
            Box(Modifier.padding(end = 14.dp).size(40.dp).clip(CircleShape).background(back), contentAlignment = Alignment.Center) {
                Icon(icon.icon, contentDescription = null, tint = if (enabled) tint else colors.muted, modifier = Modifier.size(22.dp))
            }
        }
        is RowIcon.Letter -> Box(Modifier.padding(end = 14.dp).size(40.dp).clip(CircleShape).background(colors.accent), contentAlignment = Alignment.Center) {
            // A picture of the name that stands next to it: not read, and never larger than its circle.
            Text(
                firstLetter(icon.name),
                style = TickTheme.type.body.copy(fontSize = with(LocalDensity.current) { 18.dp.toSp() }),
                fontWeight = FontWeight.SemiBold,
                color = colors.accentText,
                modifier = Modifier.clearAndSetSemantics { },
            )
        }
    }
}

/** The first letter of [name] as a capital, whole also when it is a character of two (an emoji); "" for no name. */
internal fun firstLetter(name: String): String = name.trim().let { if (it.isEmpty()) "" else it.substring(0, it.offsetByCodePoints(0, 1)).uppercase() }
