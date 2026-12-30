package nl.detussenpartij.tick.feature.aiduration

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.ai.EstimateWatch
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.TaskRowSlot
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.sync.SyncRound
import nl.detussenpartij.tick.logic.TaskDuration
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.feature.ai.AiSwitch
import nl.detussenpartij.tick.feature.ai.aiSection

/**
 * How long a task takes (test feature "aiduration", public/aiduration.js): behind the time in the row of an open task,
 * and the section "How long" in its detail panel, with a few times to tap. The server estimates it with AI in the
 * background, from the title of a new task; the app only shows that and sends a choice made by hand, through the
 * outbox, so choosing works without a connection. A task nothing is known of takes the standard half hour.
 *
 * Only on a Tick whose server says so for this person ([TaskDuration.SERVER_FLAG]: the test feature is listed, there is
 * AI, no demo). "Add to calendar" makes the appointment as long as the task while this feature is on (feature `detail`).
 */
object AiDurationFeature : Feature {
    override val id = TaskDuration.FEATURE
    override val name: (@Composable () -> String) = { stringResource(R.string.ai_f_duration) }
    override val about: (@Composable () -> String) = { stringResource(R.string.ai_f_duration_note) }

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(TaskDuration.SERVER_FLAG)

    override fun settings(server: ServerConfig) = listOf(aiSection(id, R.string.ai_f_duration, order = 30, words = R.string.nat_find_duration) { AiSwitch(this, stringResource(R.string.ai_f_duration_note)) })

    /** `durationMeta`: on every open task and subtask. */
    override val taskRowSlot = TaskRowSlot(shows = { !it.done }, order = TaskRowSlot.DURATION, openOnly = true, content = { DurationMark(it) })

    /** `durationSection`: between the lines and the notes, not in the composer. */
    override fun timelineLines() = listOf(
        TimelineLine(
            id = "aiduration",
            order = TimelineOrder.DURATION,
            ownCard = true,
            section = true,
            shows = { task, _ -> task != null },
            content = { DurationSection() },
        ),
    )

    @Volatile private var watch: EstimateWatch? = null
    private val hook: suspend (Context, SyncRound) -> Unit = { _, round -> watch?.afterRound(round) }

    override fun start(ctx: FeatureContext) {
        val core = TickCore.peek() ?: return
        stop()
        watch = EstimateWatch(core.scope) { core.engine.sync(Parts.TASKS) }
        SyncHooks.afterSync += hook
    }

    override fun stop() {
        SyncHooks.afterSync -= hook
        watch?.stop()
        watch = null
    }
}
