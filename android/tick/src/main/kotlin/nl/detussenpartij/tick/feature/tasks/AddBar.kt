package nl.detussenpartij.tick.feature.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.nav.LocalPlace
import nl.detussenpartij.tick.core.tasklist.LocalTopCard
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.tasklist.TopCard
import nl.detussenpartij.tick.core.tasklist.rememberAddButtons

/**
 * The bar "New task…" above the tasks (the closed `#add` of the web app): a round plus, what a new task here is for,
 * and at the end the buttons of features (the microphone). A tap opens the card for a new task, for the list that is
 * open. It is the first thing in every list one can add to (Today, all tasks, the Inbox and the other lists; not
 * Completed or the trash) and scrolls away with it. In a search it is there until something is typed, and a tap on it
 * closes that search (`syncAdd` in public/sidebar.js).
 *
 * While a new task is being made the card ([Composer]) stands here in its place, with the tasks under it.
 */
@Composable
internal fun AddBar(view: TaskView) {
    val card = LocalTopCard.current?.content
    if (card != null) card() else ClosedBar(view)
}

@Composable
private fun ClosedBar(view: TaskView) {
    val colors = TickTheme.colors
    val nav = LocalNavigator.current
    val list = (view as? TaskView.OneList)?.name ?: Task.INBOX
    val buttons = rememberAddButtons()
    val place = LocalPlace.current
    val card = LocalTopCard.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = TickTheme.spacing.pad, end = TickTheme.spacing.pad, top = 6.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.accent.copy(alpha = 0.13f))
            .clickable(role = Role.Button) {
                if (place?.id == Dest.SEARCH) {
                    nav.close(place.id, place.arg)
                    card?.ask() // the list under it may have been scrolled
                }
                nav.open(Dest.ADD, view.arg)
            }
            .heightIn(min = 48.dp)
            .padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(colors.accent), contentAlignment = Alignment.Center) {
            Icon(TickIcons.Plus, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(14.dp))
        }
        Text(
            addPlaceholder(view, list),
            style = TickTheme.type.body,
            fontWeight = FontWeight.SemiBold,
            color = colors.link,
            maxLines = if (largeText()) 3 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        )
        for (button in buttons) button(list)
    }
}

/**
 * How the card for a new task looks in the list (`#add` with the cursor in it, and `#add.open` once there is something
 * in it): a grey field, then a card with a shadow; with the cursor in it an outline in the accent colour.
 *
 * @param onCursor the cursor came into the card, or left it.
 */
@Composable
internal fun TopCardLook(top: TopCard, open: Boolean, onCursor: (inside: Boolean) -> Unit, content: @Composable () -> Unit) {
    val colors = TickTheme.colors
    val shape = RoundedCornerShape(10.dp)
    // However far the list is scrolled, the card stays what it is: the cursor in the notes, a chooser that is open.
    val row = LocalPinnableContainer.current
    DisposableEffect(row) {
        val held = row?.pin()
        onDispose { held?.release() }
    }
    val life = LocalLifecycleOwner.current.lifecycle
    var inside by remember { mutableStateOf(false) }
    val outline = when {
        !inside -> colors.line
        open -> lerp(colors.line, colors.accent, 0.6f)
        else -> colors.accent
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = TickTheme.spacing.pad, end = TickTheme.spacing.pad, top = 6.dp, bottom = 8.dp)
            .onGloballyPositioned { top.bounds = it.boundsInRoot() }
            .then(if (open) Modifier.shadow(3.dp, shape) else Modifier)
            .clip(shape)
            .background(if (open) colors.card else colors.fill)
            .border(1.dp, outline, shape)
            .onFocusChanged {
                if (it.hasFocus == inside) return@onFocusChanged
                inside = it.hasFocus
                top.typing = inside
                // The window that is taken down (the phone is turned) takes the cursor along: nobody left the card.
                if (life.currentState.isAtLeast(Lifecycle.State.STARTED)) onCursor(inside)
            }
            .padding(start = 6.dp, end = 8.dp, bottom = if (open) 6.dp else 0.dp),
    ) { content() }
}

/** What the empty field for a new task says: for today, for the list it goes to, or just a new task. */
@Composable
internal fun addPlaceholder(view: TaskView, list: String): String = when {
    view == TaskView.Today -> stringResource(R.string.today_add_placeholder)
    list != Task.INBOX -> stringResource(R.string.sidebar_add_to_list, list)
    else -> stringResource(R.string.ui_new_task_placeholder)
}
