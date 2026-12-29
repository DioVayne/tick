package nl.detussenpartij.tick.feature.hatrigger

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.KeepsUnsent
import nl.detussenpartij.tick.core.feature.TaskRowSlot
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.taskedit.AfterCreate
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.taskedit.Later
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.taskedit.Waiting
import nl.detussenpartij.tick.core.triggers.TriggerState
import nl.detussenpartij.tick.why

/**
 * Home Assistant triggers (public/hatrigger.js): "Notify when Sam comes home". A task can wait for one or more
 * triggers from Home Assistant, yours or ones someone shares with you; the first that goes off gives one
 * notification. The feature adds the line to the composer and the detail panel, and the bolt to the row of a task
 * that waits.
 *
 * Every Tick has the routes; the line only shows when you have triggers (or the task has one), so the feature
 * itself is always there and has no switch: without Home Assistant it draws nothing and asks the server one small
 * question when a task or the composer opens. Sharing your triggers is in Tick in the browser.
 */
object HaTriggerFeature : Feature, AfterCreate, KeepsUnsent {
    override val id = "hatrigger"
    override val name: (@Composable () -> String) = { stringResource(R.string.hatrigger_settings) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_hatrigger) }

    override val userSwitchable: Boolean get() = false

    override fun timelineLines(): List<TimelineLine> = listOf(HaTriggerTimelineLine)

    override val taskRowSlot = TaskRowSlot(shows = ::waitsForTrigger, order = TaskRowSlot.TRIGGER, content = { TriggerMark() })

    // ---------- a new task (AfterCreate) ----------

    /** The draft field the composer's line keeps the chosen trigger ids in. */
    override val draftField: String get() = DRAFT

    /**
     * `linkTriggers` in hatrigger.js: the choice is saved once the server has the new task. A repeat would replace the
     * whole choice and make a trigger that went off ready again, so a task that has triggers by now is left as it is: this
     * choice, or a newer one that was made in the task itself.
     */
    override suspend fun send(context: Context, repo: TickRepository, later: Later): AfterCreate.Sent {
        val chosen = ids(later.value)
        if (chosen.isEmpty()) return AfterCreate.Sent.DONE
        var known = repo.triggers.state.first()
        if (later.again || known.chosen(chosen).size < chosen.size) {
            val res = repo.triggers.refresh()
            if (res !is Online.Ok) return ended(context, later, res)
            known = repo.triggers.state.first()
        }
        val ids = known.chosen(chosen).map { it.id }
        if (known.links[later.taskId]?.ids.orEmpty().isNotEmpty()) return without(context, later, chosen - ids.toSet())
        if (ids.isEmpty()) return without(context, later, chosen)
        val res = repo.triggers.link(later.taskId, ids)
        if (res !is Online.Ok) return ended(context, later, res)
        // The server leaves out what it does not know, and the list on the phone can be old.
        return without(context, later, chosen - repo.triggers.state.first().links[later.taskId]?.ids.orEmpty().toSet())
    }

    /** The rest is done; [gone] cannot be: gone from Home Assistant, or not shared any more. */
    private suspend fun without(context: Context, later: Later, gone: List<String>): AfterCreate.Sent {
        if (gone.isEmpty()) return AfterCreate.Sent.DONE
        val say = { Tell.show(context, R.string.err_hatrigger_unknown) }
        val parts = gone.map(::JsonPrimitive)
        if (gone.size == ids(later.value).size) return later.notDone(parts, UNKNOWN, say = say)
        if (later.known) {
            later.stays(parts, UNKNOWN)
            say()
        }
        return AfterCreate.Sent.DONE
    }

    private val UNKNOWN = ServerError("err.hatrigger_unknown")

    private suspend fun ended(context: Context, later: Later, res: Online): AfterCreate.Sent = when {
        res is Online.Ok -> AfterCreate.Sent.DONE
        res is Online.Offline -> AfterCreate.Sent.OFFLINE
        res is Online.Refused && res.passing && !later.last -> AfterCreate.Sent.TROUBLE
        else -> later.notDone(ids(later.value).map(::JsonPrimitive), (res as Online.Refused).error, again = res.passing) { failure(context, res)?.let { Tell.show(context, it) } }
    }

    override suspend fun there(context: Context, repo: TickRepository, taskId: String, part: JsonElement): AfterCreate.There? {
        if (repo.triggers.refresh() !is Online.Ok) return null
        return if (key(part) in repo.triggers.state.first().links[taskId]?.ids.orEmpty()) AfterCreate.There.YES else AfterCreate.There.NO
    }

    override suspend fun tooLate(context: Context, repo: TickRepository, part: JsonElement, there: AfterCreate.There): String {
        val name = repo.triggers.state.first().names(listOf(key(part))).firstOrNull() ?: context.getString(R.string.hatrigger_settings)
        return context.getString(R.string.nat_later_sent, name)
    }

    @Composable
    override fun waiting(task: Task, part: JsonElement): Waiting {
        val repo = LocalRepository.current
        val known by remember(repo) { repo.triggers.state }.collectAsStateWithLifecycle(TriggerState.NONE)
        val name = known.names(listOf(key(part))).firstOrNull()
        return Waiting(name ?: stringResource(R.string.hatrigger_settings), EditIcons.Bolt, StepColors.homeAssistant)
    }

    override suspend fun nameOf(repo: TickRepository, part: JsonElement): String? = repo.triggers.state.first().names(listOf(key(part))).firstOrNull()

    @Composable
    override fun refused(task: Task, part: JsonElement, name: String?): Waiting? {
        val repo = LocalRepository.current
        val known by remember(repo) { repo.triggers.state }.collectAsStateWithLifecycle(TriggerState.NONE)
        if (key(part) in known.links[task.id]?.ids.orEmpty()) return null
        return waiting(task, part).let { if (name == null) it else Waiting(name, it.icon, it.tint) }
    }

    override suspend fun unsent(context: Context, repo: TickRepository): Unsent? = Unsent(repo.later.waiting(DRAFT), R.string.nat_unsent_triggers)

    const val DRAFT = "@hatrigger"

    /** The ids in a draft field. */
    internal fun ids(value: JsonElement?): List<String> = (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }

    /** What to say when a choice was not saved; null when it was. The web app shows the server's reason. */
    internal fun failure(context: Context, res: Online): String? = when (res) {
        is Online.Ok -> null
        Online.Offline -> context.getString(R.string.map_online_only)
        is Online.Refused -> context.why(res.error) ?: context.getString(R.string.map_something_wrong)
    }
}
