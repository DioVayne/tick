package nl.detussenpartij.tick.core.sharing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.BoxButton
import nl.detussenpartij.tick.core.design.BoxKind
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText

/*
 * The parts of the two share windows of the web app (`openShareDialog` in public/share.js, `openListShareDialog` in
 * public/sharedlist.js), and of the block with who is on a task (`fillShareBox`).
 */

/** Whom an invitation is for: someone of this Tick, or what was typed (then [id] is null). */
data class Invitee(val id: String?, val name: String) {
    /** What the server is told: `to_user` with an id, or `to` with the name or e-mail address. */
    val field: Pair<String, String> get() = if (id != null) "to_user" to id else "to" to name
}

/**
 * What is chosen in a share window, to keep over a rotation or a stop of the app: someone of this Tick by a tap, or a
 * name that was typed, which goes before a choice. When only one person can be invited they are chosen already, until
 * somebody chooses otherwise.
 */
class WhoDesk(id: String? = null, typed: String = "", touched: Boolean = false, error: String? = null) {
    private var id by mutableStateOf(id)
    private var touched by mutableStateOf(touched)

    var typed by mutableStateOf(TextFieldValue(typed, TextRange(typed.length)))
        private set

    /** What went wrong the last time, until something else is chosen. */
    var error by mutableStateOf(error)

    /** Who is chosen among [people]; null for nobody. */
    fun who(people: List<Person>): Invitee? {
        val name = typed.text.trim()
        if (name.isNotEmpty()) return Invitee(null, name)
        val one = if (touched) people.firstOrNull { it.id == id } else people.singleOrNull()
        return one?.let { Invitee(it.id, it.name) }
    }

    /** A tap on [person]; on the one who is chosen it takes the choice back. */
    fun tap(person: Person, people: List<Person>) {
        id = person.id.takeIf { who(people)?.id != it }
        touched = true
        typed = TextFieldValue("")
        error = null
    }

    fun type(value: TextFieldValue) {
        if (value.text != typed.text) error = null
        if (value.text.isNotBlank()) {
            id = null
            touched = true
        }
        typed = value
    }

    /** Ready for the next one. */
    fun clear() {
        id = null
        touched = false
        typed = TextFieldValue("")
        error = null
    }

    /** What to keep over a rotation: plain values. */
    fun keep(): List<Any?> = listOf(id, typed.text, touched, error)

    companion object {
        /** What [keep] gave, as a desk again. */
        fun of(kept: List<Any?>) = WhoDesk(kept[0] as String?, kept[1] as String, kept[2] as Boolean, kept[3] as String?)

        val Saver = listSaver<WhoDesk, Any?>(save = { it.keep() }, restore = { of(it) })
    }
}

/** The people of this Tick as chips, and under them the field for a name or an e-mail address ([email]: only an address). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WhoPick(desk: WhoDesk, people: List<Person>, label: String, hint: String, enabled: Boolean, email: Boolean = false, onChange: () -> Unit = {}, onDone: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val chosen = desk.who(people)?.id
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = type.meta, color = colors.muted)
        if (people.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (person in people) {
                    val on = person.id == chosen
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .widthIn(min = 48.dp)
                            .selectable(selected = on, enabled = enabled, role = Role.Button) {
                                desk.tap(person, people)
                                onChange()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .clip(TickTheme.shapes.pill)
                                .background(if (on) colors.accent else colors.card)
                                .border(1.dp, if (on) colors.accent else colors.line, TickTheme.shapes.pill)
                                .heightIn(min = 36.dp)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(person.name, style = type.body, color = if (on) colors.accentText else colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        TickField(
            desk.typed,
            {
                desk.type(it)
                onChange()
            },
            label = hint,
            modifier = Modifier.fillMaxWidth(),
            maxLength = 254,
            email = email,
            onDone = onDone,
        )
        desk.error?.let { Text(it, style = type.label, color = colors.danger, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) }
    }
}

/**
 * "How": a card for each form, with what it means in it (`.share-mode`), the chosen one light blue. [name] and [about]
 * give the words of a form.
 */
@Composable
fun ModeCards(label: String, mode: ShareMode, modes: List<ShareMode>, name: @Composable (ShareMode) -> String, about: @Composable (ShareMode) -> String, enabled: Boolean, onMode: (ShareMode) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val shape = TickTheme.shapes.control
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = type.meta, color = colors.muted)
        for (m in modes) {
            val on = m == mode
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(if (on) colors.sel else colors.card)
                    .border(1.dp, if (on) colors.accent else colors.line, shape)
                    .selectable(selected = on, enabled = enabled, role = Role.RadioButton) { onMode(m) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // As small as a browser draws it.
                Canvas(Modifier.padding(top = 5.dp).size(13.dp)) {
                    val line = (if (on) 1.5.dp else 1.dp).toPx()
                    drawCircle(if (on) colors.accent else colors.muted, (size.minDimension - line) / 2, style = Stroke(line))
                    if (on) drawCircle(colors.accent, size.minDimension * 0.3f)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name(m), style = type.body, fontWeight = FontWeight.Bold, color = colors.text)
                    Text(about(m), style = type.meta, color = colors.muted)
                }
            }
        }
    }
}

/** The buttons at the bottom right of a window (`.dialog-buttons`); with large text they go under each other. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DialogButtons(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { content() }
}

/** A question in a window (`ask` in public/dialog.js): Cancel, and the button that goes through with it. */
@Composable
fun AskWindow(title: String, text: String, confirm: String, cancel: String, busy: Boolean, danger: Boolean = true, onConfirm: () -> Unit, onCancel: () -> Unit) {
    TickDialogInScreen(onDismiss = onCancel, title = title, text = text) {
        DialogButtons {
            BoxButton(cancel, onCancel, enabled = !busy)
            BoxButton(confirm, onConfirm, kind = if (danger) BoxKind.Danger else BoxKind.Primary, enabled = !busy)
        }
    }
}

/** The first letter of someone's name in a coloured circle; [me] in grey. It says nothing: the name stands beside it. */
@Composable
fun Avatar(name: String, me: Boolean, modifier: Modifier = Modifier) {
    val colors = TickTheme.colors
    val letter = name.trim().let { if (it.isEmpty()) "" else String(Character.toChars(it.codePointAt(0))) }.uppercase()
    Box(
        modifier.size(32.dp).clip(CircleShape).background(if (me) colors.fill else colors.accent.copy(alpha = 0.24f).compositeOver(colors.card)).clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Text(letter, style = TickTheme.type.meta, fontWeight = FontWeight.SemiBold, color = if (me) colors.muted else colors.link, maxLines = 1)
    }
}

/**
 * Someone on a shared task (`.share-list li`): the circle, the name, how it stands with them in a grey pill, and at
 * most one small button at the end. What does not fit goes to the next line, as with large text.
 *
 * @param actionSays what a screen reader says for the button ("Alex: Remove").
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonRow(name: String, state: String, me: Boolean, modifier: Modifier = Modifier, action: String? = null, actionSays: String? = null, enabled: Boolean = true, onAction: () -> Unit = {}) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Avatar(name, me)
        FlowRow(
            Modifier.weight(1f).padding(vertical = 6.dp).semantics(mergeDescendants = true) { },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(name, style = type.row, fontWeight = FontWeight.Medium, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Box(Modifier.clip(TickTheme.shapes.pill).background(colors.fill).padding(horizontal = 10.dp, vertical = 3.dp)) {
                Text(state, style = type.small, color = colors.muted)
            }
        }
        if (action != null) BoxButton(action, onAction, small = true, enabled = enabled, says = actionSays)
    }
}

/** Someone in a shared list, in its window: the name, and at the end how it stands with them and a small button. */
@Composable
fun MemberLine(name: String, state: String, action: String? = null, actionSays: String? = null, enabled: Boolean = true, onAction: () -> Unit = {}) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // With large text the state would take all the room and the name would be gone: it goes under the name then.
        if (largeText()) Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }) {
            Text(name, style = type.row, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(state, style = type.meta, color = colors.muted)
        } else Row(
            Modifier.weight(1f).semantics(mergeDescendants = true) { },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(name, style = type.row, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(state, style = type.meta, color = colors.muted)
        }
        if (action != null) BoxButton(action, onAction, small = true, enabled = enabled, says = actionSays)
    }
}
