package nl.detussenpartij.tick.feature.attachments

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import kotlinx.serialization.json.JsonElement
import nl.detussenpartij.tick.QuickAddActivity
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.feature.TaskRowSlot
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.tasklist.RowMark

/**
 * Photos and files with a task (public/attachments.js; the server keeps them: src/attachments.ts).
 *
 * - The detail panel shows the block Attachments under the subtasks: photos as thumbnails, other files as lines,
 *   uploads with a bar, and "Add photo or file". A tap on a photo shows it large; another file opens in an app that
 *   can show it.
 * - The composer has the line "Photo or file" behind "Description, subtasks or attachment"; what was picked is sent
 *   once the server has the new task ([AfterCreate]).
 * - A task row shows a clip with the number of attachments.
 *
 * Exists only on a Tick whose server keeps files (`attachments` in its settings). Adding, deleting and fetching a
 * file need a connection; what a task has is in the app's own copy of the task, so the block is there at once.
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
     * The new task is on the server: what was picked in the composer goes to it (`afterCreate` in
     * public/composer.js). A failure is a message per file, as when adding from the task itself.
     */
    override suspend fun created(context: Context, repo: TickRepository, taskId: String, value: JsonElement) {
        AttachHub.of(context, repo).uploads.add(taskId, Pick.list(value))
    }

    /** A photo that was taken for it belongs to the task from here on, also when the server is out of reach for days. */
    override suspend fun made(context: Context, repo: TickRepository, taskId: String, value: JsonElement) {
        repo.attachments.batch { mine -> AttachHub.of(context, repo).kept.keep(mine, Pick.list(value), taskId) }
    }

    /** Files that are elsewhere on the phone are added again later, from the task: the app need not read these any more. */
    override suspend fun missed(context: Context, repo: TickRepository, taskId: String, value: JsonElement) {
        AttachHub.of(context, repo).uris.let { uris -> Pick.list(value).forEach(uris::giveBack) }
    }

    /** The photos that wait on the phone ([KeptPhotos]). */
    override suspend fun unsent(context: Context, repo: TickRepository): Unsent? {
        val kept = AttachHub.of(context, repo).kept
        if (kept.waiting() == 0) return null
        // What waited too long, and is not shown any more, goes first.
        repo.sessions.peek()?.let { kept.look(it) }
        return kept.waiting().takeIf { it > 0 }?.let { Unsent(it, R.string.nat_unsent_photos) }
    }
}
