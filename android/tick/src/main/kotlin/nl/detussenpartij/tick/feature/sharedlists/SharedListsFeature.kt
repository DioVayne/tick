package nl.detussenpartij.tick.feature.sharedlists

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ListPart
import nl.detussenpartij.tick.core.feature.TaskRowSlot
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.sharing.ListShare
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sharing.Sharing
import nl.detussenpartij.tick.core.sharing.SharingLook

/**
 * Lists you keep together with others (public/sharedlist.js): who is in a list and inviting, removing and leaving
 * (from the menu of the list), the invitations to lists on top of the task screens, who takes a task on ("Take it",
 * on the row and in the task), a notification for one task, and under a shared list what was ticked off and by whom.
 *
 * Only there when this Tick has someone to share with (`Sharing.possible`). Taking a task on and "notify me" show at
 * once and wait for a connection like every change of a task; the rest needs the server, as in the web app.
 */
object SharedListsFeature : Feature {
    override val id = "sharedlists"

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(Sharing.FLAG)

    override val name: (@Composable () -> String) = { stringResource(R.string.nat_sharedlists_switch) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_sharedlists) }

    override fun destinations() = listOf(
        // The argument is the list's name; with "\nleave" behind it the sheet opens on the question to leave.
        Destination(id = Dest.LIST_SHARE, label = { stringResource(R.string.slist_shared_list) }, overlay = true, content = { arg -> MembersSheet(arg) }),
        Destination(id = Dest.LIST_INVITES, label = { stringResource(R.string.nat_invites_title) }, overlay = true, content = { ListInvitesSheet() }),
    )

    override val taskRowSlot = TaskRowSlot(shows = Claims::onRow, order = TaskRowSlot.CLAIM, content = { ClaimMark(it) })

    override fun timelineLines() = listOf(
        TimelineLine(
            id = "sharedlists.claim",
            order = TimelineOrder.WATCH - 10,
            icon = TickIcons.User,
            label = { stringResource(R.string.slist_i_take) },
            shows = { task, _ -> task != null && Claims.onRow(task) },
            content = { ClaimLine() },
        ),
        TimelineLine(
            id = "sharedlists.watch",
            order = TimelineOrder.WATCH,
            icon = TickIcons.Eye,
            label = { stringResource(R.string.slist_watch) },
            shows = { task, _ -> task != null && watchShown(task) },
            content = { WatchLine() },
        ),
    )

    override fun listParts(): List<ListPart> {
        val look = SharingLook()
        return listOf(
            ListPart(id = "sharedlists.invites", above = true, known = { look.known() }) { ListInvites(first = look.state) },
            ListPart(id = "sharedlists.done", above = false) { view -> TickedBlock(view) },
        )
    }
}

/** "Notify me when this is ticked off": only where the list does not notify for every task already (`drawRail`). */
@Composable
private fun watchShown(task: Task): Boolean {
    if (!ShareRules.inSharedList(task)) return false
    val lists by LocalRepository.current.lists.collectAsStateWithLifecycle(emptyList())
    val notifies = lists.firstOrNull { it.name == task.list }?.let(ListShare::of)?.notifyDone ?: false
    return ShareRules.watchable(task, notifies)
}

/** A short message over the screen, as `toast` in the web app. */
internal fun Context.toast(text: String) {
    if (text.isNotBlank()) Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
}
