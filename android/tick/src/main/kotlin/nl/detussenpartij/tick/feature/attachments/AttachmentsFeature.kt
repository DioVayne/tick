package nl.detussenpartij.tick.feature.attachments

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.QuickAddActivity
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.feature.TaskRowSlot
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.taskedit.AfterCreates
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.taskedit.Later
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.taskedit.Waiting
import nl.detussenpartij.tick.core.tasklist.RowMark
import java.util.UUID

/**
 * Photos and files with a task (public/attachments.js; the server keeps them: src/attachments.ts).
 *
 * - The detail panel shows the block Attachments under the subtasks: photos as thumbnails, other files as lines,
 *   and "Add photo or file". A tap on a photo shows it large; another file opens in an app that can show it.
 * - The composer has the line "Photo or file" behind "Description, subtasks or attachment"; what was picked is sent
 *   once the server has the new task ([AfterCreate]).
 * - A task row shows a clip with the number of attachments.
 *
 * Exists only on a Tick whose server keeps files (`attachments` in its settings). What is added waits on the phone until
 * the server has it ([add]); what the server refuses stays with the task as not added, with why, until the person takes
 * that away ([KeptPhotos.refused]). Deleting and fetching a file need a connection; what a task has is in the app's own copy of
 * the task, so the block is there at once.
 * Photos, files and the camera come through the system's own screens: the app asks no permission for them.
 */
object AttachmentsFeature : Feature, AfterCreate, KeepsUnsent {
    override val id = "attachments"
    override val name: (@Composable () -> String) = { stringResource(R.string.att_title) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_attachments) }

    /** The server's setting that says this Tick keeps files. */
    const val SERVER_FLAG = "attachments"

    init {
        // The window of Quick add runs without this list of features: it asks for the files itself.
        QuickAddActivity.files = QuickAttach
        // The files the app fetched belong to the account that fetched them: gone with it.
        SyncHooks.accountWiped += { context -> AttachHub.wipe(context, mayReturn) }
    }

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(SERVER_FLAG)

    override val userSwitchable = true

    /** The clip with the number in a task row (`.att` in public/render.js). */
    override val taskRowSlot = TaskRowSlot(
        shows = { Attachment.count(it) > 0 },
        order = TaskRowSlot.FILES,
        content = { task ->
            val count = remember(task.raw) { Attachment.count(task) }
            if (count > 0) RowMark(EditIcons.Clip, says = stringResource(R.string.att_count, count), text = count.toString())
        },
    )

    override fun timelineLines() = listOf(
        TimelineLine(
            id = "attachments",
            order = TimelineOrder.ATTACHMENT,
            label = { stringResource(R.string.add_attach) },
            section = true,
        ) { AttachLine() },
    )

    override val draftField = Pick.FIELD

    /**
     * [picks] are for the task [taskId], that is there already (`addFiles` in public/attachments.js). They are written
     * down before anything else and stay until the server has them, as what was picked for a new task; without a connection
     * the app says that they follow.
     */
    internal suspend fun add(context: Context, repo: TickRepository, taskId: String, picks: List<Pick>) {
        val app = context.applicationContext
        AfterCreates.add(app, repo, taskId, this, picks.map { it.copy(added = UUID.randomUUID().toString()).toJson() }) { app.say(Say(R.string.nat_att_follows), ok = true) }
    }

    /**
     * The task is on the server: what was picked for it goes to it (`afterCreate` in public/composer.js). What cannot be
     * done is a message per file.
     */
    override suspend fun send(context: Context, repo: TickRepository, later: Later): AfterCreate.Sent = AttachHub.of(context, repo).uploads.send(later)

    /**
     * What was picked belongs to the task from here on, also when the server is out of reach for days: a photo that was
     * taken for it, and a copy of what is of another app.
     */
    override suspend fun made(context: Context, repo: TickRepository, taskId: String, value: JsonElement): JsonElement? =
        repo.attachments.batch { mine -> Pick.json(AttachHub.of(context, repo).own(mine, taskId, Pick.list(value))) }

    override fun key(part: JsonElement): String = pick(part)?.id.orEmpty()

    private fun pick(part: JsonElement): Pick? = (part as? JsonObject)?.let(Pick::of)

    override val oneByOne: Boolean get() = true

    override suspend fun forget(context: Context, repo: TickRepository, taskId: String, part: JsonElement) {
        val pick = pick(part) ?: return
        val hub = AttachHub.of(context, repo)
        hub.kept.forget(taskId, pick)
        hub.giveBack(pick)
        repo.attachments.batch { mine -> hub.kept.look(mine) }
    }

    override suspend fun there(context: Context, repo: TickRepository, taskId: String, part: JsonElement): AfterCreate.There? {
        val pick = pick(part) ?: return AfterCreate.There.NO
        return AttachHub.of(context, repo).uploads.there(taskId, pick)
    }

    override suspend fun tooLate(context: Context, repo: TickRepository, part: JsonElement, there: AfterCreate.There): String {
        val pick = pick(part)
        val name = pick?.name ?: pick?.went?.first ?: context.getString(R.string.nat_later_file)
        return context.getString(if (there == AfterCreate.There.MAYBE) R.string.nat_later_file_maybe else R.string.nat_later_sent, name)
    }

    @Composable
    override fun waiting(task: Task, part: JsonElement): Waiting? {
        val pick = remember(part) { pick(part) } ?: return null
        val context = LocalContext.current
        val repo = LocalRepository.current
        val hub = remember(repo) { AttachHub.of(context, repo) }
        val name by produceState(pick.name ?: stringResource(R.string.nat_later_file), hub, pick) { if (pick.name == null) value = hub.reader.name(pick) }
        val uploading by hub.uploads.state.collectAsState()
        val progress = uploading[task.id]?.firstOrNull { it.pick == pick.id }?.progress
        return Waiting(name, EditIcons.Clip, StepColors.attachment, progress, only = pick.camera) { PickPicture(hub, pick) }
    }

    /** What was added to a task that was there already stands above "Add photo or file", where it was added. */
    override fun inOwnBlock(part: JsonElement): Boolean = pick(part)?.added != null

    /** The photos and files that wait on the phone ([KeptPhotos]), and those that wait where they are. Not what was refused: that is still where it was picked. */
    override suspend fun unsent(context: Context, repo: TickRepository): Unsent? {
        val hub = AttachHub.of(context, repo)
        // What waited too long, and is not shown any more, goes first.
        if (hub.kept.waiting() > 0) repo.sessions.peek()?.let { hub.kept.look(it) }
        val kept = hub.kept.whatWaits()
        val lent = hub.lent()
        val count = kept.size + lent.size
        return if (count == 0) null else Unsent(count, if (lent.isEmpty() && kept.all { it.picture }) R.string.nat_unsent_photos else R.string.nat_unsent_files)
    }
}
