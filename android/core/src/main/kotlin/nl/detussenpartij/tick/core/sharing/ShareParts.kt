package nl.detussenpartij.tick.core.sharing

import androidx.compose.foundation.background
import nl.detussenpartij.tick.core.design.TickSheet
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.BarButton
import nl.detussenpartij.tick.core.design.BarButtonSize
import nl.detussenpartij.tick.core.design.BarRow
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText

/** The icons of sharing, the same paths as public/icons.js. */
object ShareIcons {
    /** Two people: a shared task, a shared list (`users`). */
    val Users: ImageVector by lazy {
        ImageVector.Builder(name = "users", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes("M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM2 21v-1a6 6 0 0 1 6-6h2a6 6 0 0 1 6 6v1M16 3.1a4 4 0 0 1 0 7.8M22 21v-1a6 6 0 0 0-4-5.6"),
                stroke = SolidColor(Color.Black), // replaced by the tint of Icon()
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
    }
}

/** A button of the blocks below: at least 48 dp high, filled for what is expected, red letters for what takes something away. */
@Composable
fun ShareButton(label: String, modifier: Modifier = Modifier, primary: Boolean = false, danger: Boolean = false, enabled: Boolean = true, says: String = label, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val fill = if (primary) colors.accent else Color.Transparent
    val ink = if (danger) colors.danger else if (primary) colors.accentText else colors.text
    val shape = TickTheme.shapes.control
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (enabled) fill else fill.copy(alpha = fill.alpha * 0.4f))
            .then(if (primary) Modifier else Modifier.border(1.dp, colors.line, shape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (says != label) Modifier.semantics { contentDescription = says } else Modifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TickTheme.type.label, fontWeight = FontWeight.SemiBold, color = if (enabled) ink else ink.copy(alpha = 0.5f), textAlign = TextAlign.Center)
    }
}

/**
 * An invitation that waits for an answer, as the bar on top of the list in the web app (`.invite` in public/style.css):
 * what is offered and by whom in plain letters, and Decline and Accept: under it on the left, or on a wide screen next to it. While [busy] (the answer is
 * on its way) the buttons rest. With [report] (a public Tick) there is a third button in front of them, that opens the
 * report sheet.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InviteBar(text: String, accept: String, decline: String, busy: Boolean, modifier: Modifier = Modifier, report: String? = null, onReport: () -> Unit = {}, minText: Dp = 200.dp, onAccept: () -> Unit, onDecline: () -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    val shape = TickTheme.shapes.card
    BarRow(
        minText = minText,
        gap = 10.dp,
        air = BarButtonSize.Normal.air,
        modifier = modifier
            .padding(horizontal = sp.pad, vertical = sp.tight)
            .clip(shape)
            .background(colors.sel)
            .border(1.dp, colors.accent, shape)
            .padding(horizontal = sp.block, vertical = 10.dp),
        text = { Text(text, style = TickTheme.type.body, color = colors.text) },
    ) {
        // Wraps with large text: three buttons do not fit next to each other then.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(sp.pad)) {
            if (report != null) BarButton(report, BarButtonSize.Normal, enabled = !busy, says = "$report: $text", onClick = onReport)
            BarButton(decline, BarButtonSize.Normal, enabled = !busy, says = "$decline: $text", onClick = onDecline)
            BarButton(accept, BarButtonSize.Normal, primary = true, enabled = !busy, says = "$accept: $text", onClick = onAccept)
        }
    }
}

/**
 * Someone on a shared task or in a shared list: the name, how it stands with them ("owner", "joined", "waiting for an
 * answer") and at most one button (Remove, Stop sharing).
 *
 * @param actionSays what a screen reader says for the button ("Remove Alex").
 */
@Composable
fun MemberRow(name: String, state: String?, modifier: Modifier = Modifier, action: String? = null, actionSays: String? = null, enabled: Boolean = true, onAction: () -> Unit = {}) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp).semantics(mergeDescendants = true) { }) {
            Text(name, style = type.row, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (state != null) Text(state, style = type.meta, color = colors.muted)
        }
        if (action != null) {
            Box(
                Modifier
                    .clip(TickTheme.shapes.control)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onAction)
                    .semantics { contentDescription = actionSays ?: action }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(action, style = type.label, fontWeight = FontWeight.SemiBold, color = if (enabled) colors.danger else colors.muted)
            }
        }
    }
}

/**
 * A question in the place where it was asked: [text], then Cancel and the button that goes through with it: red when
 * it takes something away ([danger]), else the plain filled one.
 */
@Composable
fun ConfirmBox(
    text: String,
    confirm: String,
    cancel: String,
    busy: Boolean,
    modifier: Modifier = Modifier,
    title: String? = null,
    danger: Boolean = true,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.control
    Column(
        modifier.fillMaxWidth().clip(shape).background(colors.fill).padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (title != null) Text(title, style = TickTheme.type.row, fontWeight = FontWeight.SemiBold, color = colors.text)
        Text(text, style = TickTheme.type.label, color = colors.text)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            ShareButton(cancel, enabled = !busy, onClick = onCancel)
            ShareButton(confirm, primary = !danger, danger = danger, enabled = !busy, onClick = onConfirm)
        }
    }
}

/**
 * Choosing whom to invite, as the share dialog of the web app: the people on this Tick as chips, and a field for a
 * name or an e-mail address. A tap on a chip chooses that person at once; what is typed is sent with [send] or the
 * keyboard's own button.
 *
 * @param label what the group is called ("With whom"); [hint] stands in the empty field.
 * @param picked the name of who is chosen now, to mark their chip (the composer, where choosing is not sending).
 * @param error what went wrong the last time, in red under the field; it is read out when it appears.
 * @param email only an e-mail address will do in the field: the keyboard for one.
 * @param refuse why what was typed will not do, in the place of [error]; null when it will. What was typed then stays.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PeoplePick(
    people: List<Person>,
    label: String,
    hint: String,
    send: String,
    busy: Boolean,
    modifier: Modifier = Modifier,
    picked: String? = null,
    error: String? = null,
    email: Boolean = false,
    refuse: (String) -> String? = { null },
    onPerson: (Person) -> Unit,
    onTyped: (String) -> Unit,
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    var typed by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var refused by rememberSaveable { mutableStateOf<String?>(null) }
    val go = {
        val text = typed.text.trim()
        if (text.isNotEmpty() && !busy) {
            refused = refuse(text)
            if (refused == null) {
                onTyped(text)
                typed = TextFieldValue("")
            }
        }
    }
    val change = { next: TextFieldValue ->
        if (next.text != typed.text) refused = null
        typed = next
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = type.meta, color = colors.muted)
        if (people.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (person in people) {
                    val on = picked == person.name
                    Box(
                        Modifier
                            .clip(TickTheme.shapes.pill)
                            .background(if (on) colors.accent else colors.fill)
                            .border(1.dp, if (on) colors.accent else colors.line, TickTheme.shapes.pill)
                            .clickable(enabled = !busy, role = Role.Button) { onPerson(person) }
                            .semantics { selected = on }
                            .heightIn(min = 44.dp)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(person.name, style = type.row, color = if (on) colors.accentText else colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        // With large text the field gets the whole width and the button a row of its own.
        if (largeText()) {
            TickField(typed, change, label = hint, modifier = Modifier.fillMaxWidth(), maxLength = 254, email = email, onDone = go)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                ShareButton(send, primary = true, enabled = typed.text.isNotBlank() && !busy, onClick = go)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TickField(typed, change, label = hint, modifier = Modifier.weight(1f), maxLength = 254, email = email, onDone = go)
                ShareButton(send, primary = true, enabled = typed.text.isNotBlank() && !busy, onClick = go)
            }
        }
        (refused ?: error)?.let { why ->
            // The field stands just above the keyboard: what comes under it is scrolled into view.
            val inView = remember { BringIntoViewRequester() }
            LaunchedEffect(why) {
                withFrameNanos { }
                inView.bringIntoView()
            }
            Text(why, style = type.label, color = colors.danger, modifier = Modifier.bringIntoViewRequester(inView).semantics { liveRegion = LiveRegionMode.Assertive })
        }
    }
}

/**
 * A sheet over the screen with a title and what waits under it: the invitations a notification was about. [none] is
 * said instead when nothing waits (null: not known yet, say nothing).
 */
@Composable
fun InvitesSheet(title: String, none: String?, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val sp = TickTheme.spacing
    val tall = LocalConfiguration.current.screenHeightDp
    TickSheet(onDismiss = onDismiss, title = title) {
        Text(
            title,
            style = TickTheme.type.heading,
            fontWeight = FontWeight.SemiBold,
            color = TickTheme.colors.text,
            modifier = Modifier.fillMaxWidth().padding(start = sp.page + sp.tight, end = sp.page, top = sp.page, bottom = sp.pad).semantics { heading() },
        )
        Column(Modifier.fillMaxWidth().heightIn(max = (tall * 0.6f).dp).verticalScroll(rememberScrollState()).padding(bottom = sp.block)) {
            content()
            if (none != null) {
                Text(none, style = TickTheme.type.body, color = TickTheme.colors.muted, modifier = Modifier.padding(horizontal = sp.page + sp.tight, vertical = sp.block))
            }
        }
    }
}
