package nl.detussenpartij.tick.feature.share

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.ListPart
import nl.detussenpartij.tick.core.feature.TaskRowSlot
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.sharing.ShareIcons
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sharing.Sharing
import nl.detussenpartij.tick.core.sharing.trouble
import nl.detussenpartij.tick.core.taskedit.NewTaskEvent
import nl.detussenpartij.tick.core.taskedit.NewTaskHooks

/**
 * Doing a task together (public/share.js): the line "Together with" in the composer and in a task, the mark on a row
 * ("Shared with Alex", "Waiting for Alex"), and the invitations of others on top of the lists, to accept or decline.
 *
 * Only there when this Tick has someone to share with (`Sharing.possible`: the server named other people, it shares
 * by e-mail address, or an invitation is waiting). Everything here needs the server, as in the web app; a task that
 * is shared while it is made is shared right after, or the app says that sharing has to wait for a connection.
 *
 * The task goes to the other as one shared task (`mode: shared`), as the composer of the web app shares. Sending a
 * copy is the web app's.
 */
object ShareFeature : Feature {
    override val id = "share"

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(Sharing.FLAG)

    override val name: (@Composable () -> String) = { stringResource(R.string.nat_share_switch) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_share) }

    override fun destinations() = listOf(
        // Where a tap on "Alex shares … with you" lands: the invitations, fetched again.
        Destination(id = Dest.SHARE_INVITES, label = { stringResource(R.string.nat_invites_title) }, overlay = true, content = { TaskInvitesSheet() }),
    )

    override val taskRowSlot = TaskRowSlot(shows = { ShareMarks.of(it) != null }, content = { ShareMarkView(it) })

    override fun timelineLines() = listOf(
        TimelineLine(
            id = "share",
            order = TimelineOrder.SHARE,
            icon = ShareIcons.Users,
            label = { stringResource(R.string.add_share) },
            ownCard = true,
            shows = { task, list -> lineShown(task, list) },
            content = { taskId -> ShareLine(taskId) },
        ),
    )

    override fun listParts() = listOf(ListPart(id = "share.invites", above = true) { TaskInvites() })

    /** The field of the composer's draft that says whom the new task is shared with; never sent with the task. */
    internal const val DRAFT = NewTaskHooks.ASIDE + "share"

    init {
        NewTaskHooks.afterAdd.add(::shareNew)
    }

    /**
     * The composer made a task that is to be shared (`afterCreate` in public/composer.js): invite now, and say how it
     * went. Without a connection the task is there and sharing is for later, from the task itself.
     */
    private suspend fun shareNew(event: NewTaskEvent) {
        val draft = event.aside[DRAFT] as? JsonObject ?: return
        val who = ShareDraft.who(draft) ?: return
        val context = event.context
        // The list was changed to a shared one after choosing: everyone in the list has the task already.
        if (event.repo.lists.first().any { it.shared && it.name == event.repo.task(event.taskId)?.list }) return
        val res = event.repo.sharing.inviteNew(event.taskId, who)
        if (context == null) return
        val text = when (res) {
            is Online.Ok -> context.getString(R.string.share_sent, draft.text("name").orEmpty())
            Online.Offline -> context.getString(R.string.add_later_offline)
            is Online.Refused -> res.trouble("")
        }
        withContext(Dispatchers.Main) { context.toast(text.orEmpty()) }
    }
}

/** Does the line belong to this task (not a subtask, not in a shared list), or to a new task in the list [list]? */
@Composable
private fun lineShown(task: Task?, list: String): Boolean {
    if (task != null) return ShareRules.shareShown(task)
    val lists by LocalRepository.current.lists.collectAsStateWithLifecycle(emptyList())
    return lists.none { it.shared && it.name == list }
}

/** A short message over the screen, as `toast` in the web app. */
internal fun Context.toast(text: String) {
    if (text.isNotBlank()) Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
}
