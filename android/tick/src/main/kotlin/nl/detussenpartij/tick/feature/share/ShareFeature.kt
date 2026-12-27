package nl.detussenpartij.tick.feature.share

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.ReportScreen
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.Tell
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
import nl.detussenpartij.tick.core.sharing.Copies
import nl.detussenpartij.tick.core.sharing.Invited
import nl.detussenpartij.tick.core.sharing.ListShare
import nl.detussenpartij.tick.core.sharing.ShareIcons
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sharing.Sharing
import nl.detussenpartij.tick.core.sharing.SharingLook
import nl.detussenpartij.tick.core.sharing.trouble
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.taskedit.AfterCreates

/**
 * Doing a task together (public/share.js and copies.js): the line "Together with" in the composer and in a task, the
 * mark on a row ("Shared with Alex", "Waiting for Alex", "Copy, also with Alex"), the line "Copies" in a task with how
 * far the others are, and the invitations of others on top of the lists, to accept or decline.
 *
 * Only there when this Tick has someone to share with (`Sharing.possible`: the server named other people, it shares
 * by e-mail address, or an invitation is waiting). Everything here needs the server, as in the web app; a task that
 * is shared while it is made is shared right after ([AfterCreate]), or the app says that sharing has to wait for a
 * connection.
 *
 * A task goes to the other as one shared task, or as a copy of their own (`mode` of `POST /api/shares`): the choice
 * is in the line, in a task as in the web app's share dialog, and in the composer too (the web app's composer always
 * shares one task).
 */
object ShareFeature : Feature, AfterCreate {
    override val id = "share"

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(Sharing.FLAG)

    override val name: (@Composable () -> String) = { stringResource(R.string.nat_share_switch) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_share) }

    override fun destinations() = listOf(
        // Where a tap on "Alex shares … with you" lands: the invitations, fetched again.
        Destination(id = Dest.SHARE_INVITES, label = { stringResource(R.string.nat_invites_title) }, overlay = true, content = { TaskInvitesSheet() }),
        // Opened by an invitation and by the menu of a list (feature `lists`), with what is reported as the argument.
        Destination(id = Dest.REPORT, label = { stringResource(R.string.report_button) }, overlay = true, content = { arg -> ReportScreen(arg) }),
    )

    override val taskRowSlot = TaskRowSlot(
        shows = { ShareMarks.of(it) != null || Copies.of(it) != null },
        order = TaskRowSlot.SHARED,
        content = {
            ShareMarkView(it)
            CopyMarkView(it)
        },
    )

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
        // The copies of a task, with how far everyone is: only in a task that has them.
        TimelineLine(
            id = "share.copies",
            order = TimelineOrder.COPIES,
            ownCard = true,
            shows = { task, _ -> task != null && remember(task.raw) { Copies.of(task) } != null },
            content = { CopiesLine() },
        ),
    )

    override fun listParts(): List<ListPart> {
        val look = SharingLook()
        return listOf(ListPart(id = "share.invites", above = true, known = { look.known() }) { TaskInvites(first = look.state) })
    }

    /** The field of the composer's draft that says whom the new task is shared with and how; never sent with the task. */
    internal const val DRAFT = AfterCreates.PREFIX + "share"

    override val draftField = DRAFT

    /**
     * The composer made a task that is to be shared (`afterCreate` in public/composer.js), and the server has it:
     * invite now, and say how it went. (Without a connection [AfterCreates] already said that sharing has to wait.)
     */
    override suspend fun created(context: Context, repo: TickRepository, taskId: String, value: JsonElement) {
        val draft = value as? JsonObject ?: return
        val who = ShareDraft.who(draft) ?: return
        // The list was changed to a shared one after choosing: everyone in the list has the task already.
        val list = repo.task(taskId)?.list
        if (repo.lists.first().any { it.shared && it.name == list }) return
        val res = repo.sharing.invite(taskId, who, ShareDraft.mode(draft))
        val text = when (res) {
            is Invited.Done -> context.getString(R.string.share_sent, draft.text("name").orEmpty())
            // Nobody can be on a task that was made a moment ago; if the server asks all the same, nothing happened.
            Invited.Confirm -> context.getString(R.string.add_later_offline)
            is Invited.Failed -> res.why.trouble(context.getString(R.string.add_later_offline))
        }
        context.toast(text.orEmpty(), ok = res is Invited.Done)
    }
}

/**
 * Does the line belong to this task (not a subtask; in a shared list only for the owner of the list, who can send a
 * copy), or to a new task in the list [list] (not in a shared list: everyone in it has the task already)?
 */
@Composable
private fun lineShown(task: Task?, list: String): Boolean {
    val lists by LocalRepository.current.lists.collectAsStateWithLifecycle(emptyList())
    val shared = lists.firstOrNull { it.shared && it.name == list }
    if (task == null) return shared == null
    return ShareRules.shareShown(task, listMine = remember(shared) { ListShare.of(shared)?.mine })
}

/** A short message over the screen, as `toast` in the web app: red unless it says that something went well ([ok]). */
internal fun Context.toast(text: String, ok: Boolean = false) {
    if (text.isNotBlank()) Tell.show(applicationContext, text, ok)
}
