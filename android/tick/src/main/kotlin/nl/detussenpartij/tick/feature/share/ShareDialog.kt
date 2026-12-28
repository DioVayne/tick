package nl.detussenpartij.tick.feature.share

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.BoxButton
import nl.detussenpartij.tick.core.design.BoxKind
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.sharing.CopyRules
import nl.detussenpartij.tick.core.sharing.CurrentShare
import nl.detussenpartij.tick.core.sharing.DialogButtons
import nl.detussenpartij.tick.core.sharing.Invitee
import nl.detussenpartij.tick.core.sharing.ModeCards
import nl.detussenpartij.tick.core.sharing.Person
import nl.detussenpartij.tick.core.sharing.ShareMode
import nl.detussenpartij.tick.core.sharing.WhoDesk
import nl.detussenpartij.tick.core.sharing.WhoPick
import nl.detussenpartij.tick.openTick
import nl.detussenpartij.tick.recipientHint

/** What the share window of a task holds: whether it is open, whom it is for and in which form. Kept over a rotation. */
internal class ShareDesk(open: Boolean = false, val who: WhoDesk = WhoDesk(), mode: ShareMode? = null) {
    var open by mutableStateOf(open)
        private set

    /** The form that was chosen; null while nobody did: then what stands ready for the person. */
    var mode by mutableStateOf(mode)

    fun open() {
        close()
        open = true
    }

    fun close() {
        open = false
        mode = null
        who.clear()
    }

    companion object {
        val Saver: Saver<ShareDesk, Any> = listSaver(
            save = { listOf(it.open, it.mode?.key) + it.who.keep() },
            restore = { kept -> ShareDesk(kept[0] as Boolean, WhoDesk.of(kept.drop(2)), ShareMode.entries.firstOrNull { it.key == kept[1] }) },
        )
    }
}

/**
 * The share window of [task] (`openShareDialog` in public/share.js): with whom (the people of this Tick, or a name or
 * e-mail address), and how: one task together or a copy each, with what both mean. For someone who is on the task
 * already a line says so, the other form stands ready and the button changes their invitation.
 *
 * @param people who can be chosen; [modes] the forms there are (in a shared list only a copy).
 */
@Composable
internal fun ShareWindow(
    desk: ShareDesk,
    task: Task,
    people: List<Person>,
    modes: List<ShareMode>,
    busy: Boolean,
    onSend: (Invitee, ShareMode, CurrentShare?) -> Unit,
    onDismiss: () -> Unit,
) {
    val repo = LocalRepository.current
    // Who can be invited: asked again when it is a while ago.
    LaunchedEffect(Unit) { repo.sharing.refresh(force = false) }
    val type = TickTheme.type
    val chosen = desk.who.who(people)
    val current = chosen?.let { CopyRules.current(task, it.id, it.name) }
    val mode = desk.mode ?: CopyRules.other(current)?.takeIf { it in modes } ?: modes.first()
    // Choosing somebody puts the form ready that would change something for them.
    fun ready() {
        val now = desk.who.who(people)?.let { CopyRules.current(task, it.id, it.name) }
        CopyRules.other(now)?.takeIf { it in modes }?.let { desk.mode = it }
    }
    val nobody = stringResource(R.string.nat_share_who_first)
    val send = {
        when {
            busy -> Unit
            chosen == null -> desk.who.error = nobody
            else -> onSend(chosen, mode, current)
        }
    }
    TickDialogInScreen(onDismiss = onDismiss, title = stringResource(R.string.share_title, task.title)) {
        WhoPick(
            desk.who,
            people,
            label = stringResource(R.string.share_to_label),
            hint = recipientHint(others = people.isNotEmpty()),
            enabled = !busy,
            email = openTick(),
            onChange = ::ready,
            onDone = send,
        )
        if (current != null) {
            val says = when (current.mode) {
                ShareMode.SHARED -> if (current.accepted) R.string.share_now_shared else R.string.share_now_shared_pending
                ShareMode.COPY -> if (current.accepted) R.string.share_now_copy else R.string.share_now_copy_pending
            }
            Text(stringResource(says, chosen.name), style = type.label, color = TickTheme.colors.text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        ModeCards(
            label = stringResource(R.string.share_mode_label),
            mode = mode,
            modes = modes,
            name = { stringResource(if (it == ShareMode.COPY) R.string.share_mode_copy else R.string.share_mode_shared) },
            about = { stringResource(if (it == ShareMode.COPY) R.string.share_mode_copy_hint else R.string.share_mode_shared_hint) },
            enabled = !busy,
        ) {
            desk.mode = it
            desk.who.error = null
        }
        DialogButtons {
            BoxButton(stringResource(R.string.dialog_cancel), onDismiss)
            BoxButton(
                stringResource(if (current != null && current.mode != mode) R.string.share_change else R.string.share_send),
                send,
                kind = BoxKind.Primary,
                enabled = !busy,
            )
        }
    }
}
