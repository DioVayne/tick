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
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.feature.ListPart
import nl.detussenpartij.tick.core.feature.TaskRowSlot
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.sharing.Copies
import nl.detussenpartij.tick.core.sharing.CopyRules
import nl.detussenpartij.tick.core.sharing.Invited
import nl.detussenpartij.tick.core.sharing.ListShare
import nl.detussenpartij.tick.core.sharing.ShareIcons
import nl.detussenpartij.tick.core.sharing.ShareMode
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sharing.Sharing
import nl.detussenpartij.tick.core.sharing.SharingLook
import nl.detussenpartij.tick.core.sharing.TaskShare
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import nl.detussenpartij.tick.core.taskedit.Later
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.taskedit.Waiting
import nl.detussenpartij.tick.trouble

/**
 * Doing a task together (public/share.js and copies.js): the line "Together with" in the composer and in a task, the
 * mark on a row ("Shared with Alex", "Waiting for Alex", "Copy, also with Alex"), the line "Copies" in a task with how
 * far the others are, and the invitations of others on top of the lists, to accept or decline.
 *
 * Only there when this Tick has someone to share with (`Sharing.possible`: the server named other people, it shares
 * by e-mail address, or an invitation is waiting). Everything here needs the server, as in the web app; a task that
 * is shared while it is made is shared right after ([AfterCreate]), or as soon as there is a connection.
 *
 * A task goes to the other as one shared task, or as a copy of their own (`mode` of `POST /api/shares`): the choice
 * is in the line, in a task as in the web app's share dialog, and in the composer too (the web app's composer always
 * shares one task).
 */
object ShareFeature : Feature, AfterCreate, KeepsUnsent {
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

    /** The list was changed to a shared one after choosing: everyone in the list has the task already. */
    override suspend fun made(context: Context, repo: TickRepository, taskId: String, value: JsonElement): JsonElement? =
        value.takeIf { sharedList(repo, taskId) == null }

    private suspend fun sharedList(repo: TickRepository, taskId: String): ListShare? {
        val list = repo.task(taskId)?.list ?: return null
        return ListShare.of(repo.lists.first().firstOrNull { it.shared && it.name == list })
    }

    /**
     * The composer made a task that is to be shared (`afterCreate` in public/composer.js), and the server has it:
     * invite now, and say how it went. The server takes a person once per task: asked again it says that they are on it
     * already, and nobody hears of it twice.
     */
    override suspend fun send(context: Context, repo: TickRepository, later: Later): AfterCreate.Sent {
        val draft = later.value as? JsonObject ?: return AfterCreate.Sent.DONE
        val who = ShareDraft.who(draft) ?: return AfterCreate.Sent.DONE
        // The list was shared while this waited, with this very person.
        val list = sharedList(repo, later.taskId)
        if (list != null && (list.owner.id == who.second || list.members.any { it.userId == who.second })) return AfterCreate.Sent.DONE
        // Or it was shared with them in the task itself, maybe in the other form: that is the newer choice.
        val task = repo.task(later.taskId)
        if (task != null && CopyRules.current(task, draft.text("to_user"), draft.text("name").orEmpty()) != null) return AfterCreate.Sent.DONE
        return when (val res = repo.sharing.invite(later.taskId, who, ShareDraft.mode(draft))) {
            is Invited.Done -> {
                if (later.seen) context.toast(context.getString(R.string.share_sent, draft.text("name").orEmpty()), ok = true)
                AfterCreate.Sent.DONE
            }
            // They are on the task (as one task) and joined: nothing left to ask.
            Invited.Confirm -> AfterCreate.Sent.DONE
            is Invited.Failed -> {
                val why = res.why
                when {
                    why is Online.Offline -> AfterCreate.Sent.OFFLINE
                    why is Online.Refused && why.key in ON_IT -> AfterCreate.Sent.DONE
                    why is Online.Refused && why.passing && !later.last -> AfterCreate.Sent.TROUBLE
                    else -> later.notDone(listOf(later.value), (why as Online.Refused).error, again = why.passing) { context.toast(context.trouble(why, "").orEmpty().ifEmpty { context.getString(R.string.map_something_wrong) }) }
                }
            }
        }
    }

    /** One person per task. */
    override fun key(part: JsonElement): String = "person"

    /**
     * Is the person on the task? They are found by id or by the name the task shows. Somebody who was typed can be
     * shown under another name than was typed, so with anybody on the task that is not certain.
     */
    override suspend fun there(context: Context, repo: TickRepository, taskId: String, part: JsonElement): AfterCreate.There? {
        val draft = part as? JsonObject ?: return AfterCreate.There.NO
        if (repo.refresh() != SyncResult.Ok) return null
        val task = repo.task(taskId) ?: return AfterCreate.There.NO
        if (CopyRules.current(task, draft.text("to_user"), draft.text("name").orEmpty()) != null) return AfterCreate.There.YES
        val somebody = TaskShare.of(task)?.members.orEmpty().isNotEmpty() || Copies.of(task) != null
        return if (draft.text("to_user") == null && somebody) AfterCreate.There.MAYBE else AfterCreate.There.NO
    }

    override suspend fun tooLate(context: Context, repo: TickRepository, part: JsonElement, there: AfterCreate.There): String {
        val draft = part as? JsonObject
        val text = when {
            there == AfterCreate.There.MAYBE -> R.string.nat_later_sent_maybe
            // A copy that was offered cannot be taken back, here or in the browser.
            ShareDraft.mode(draft) == ShareMode.COPY -> R.string.nat_later_sent_copy
            else -> R.string.nat_later_sent
        }
        return context.getString(text, draft?.text("name").orEmpty())
    }

    @Composable
    override fun waiting(task: Task, part: JsonElement): Waiting? {
        val draft = part as? JsonObject ?: return null
        val name = draft.text("name").orEmpty()
        // Shared with them in the task itself meanwhile: the line of the task says so.
        if (remember(task.raw, draft) { CopyRules.current(task, draft.text("to_user"), name) } != null) return null
        val lead = stringResource(if (ShareDraft.mode(draft) == ShareMode.COPY) R.string.nat_copy_for else R.string.add_share_set)
        return Waiting("$lead $name", ShareIcons.Users, StepColors.share)
    }

    @Composable
    override fun refused(task: Task, part: JsonElement, name: String?): Waiting? =
        waiting(task, part)?.let { Waiting((part as? JsonObject)?.text("name").orEmpty(), it.icon, it.tint) }

    /** What the server says of a person who has the task already (src/shares.ts). */
    private val ON_IT = setOf("err.share_exists", "err.copy_exists", "err.copy_exists_shared")

    override suspend fun unsent(context: Context, repo: TickRepository): Unsent? = Unsent(repo.later.waiting(DRAFT), R.string.nat_unsent_invites)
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
