package nl.detussenpartij.tick.feature.makesmaller

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.ai.SubtasksButton
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.feature.ai.AiSwitch
import nl.detussenpartij.tick.feature.ai.aiSection

/**
 * Split with AI (test feature "makesmaller", public/makesmaller.js): a button in the heading "Subtasks" of an open task.
 * The AI thinks of small steps, the smallest first; the person changes or leaves out what is no good and adds the
 * rest as subtasks. Nothing is asked of the AI before a tap on the button, and nothing is added before "Add".
 *
 * Only on a Tick whose server says so for this person ([SERVER_FLAG]: the test feature is listed, there is AI, no demo).
 */
object MakeSmallerFeature : Feature, SubtasksButton {
    override val id = "makesmaller"
    override val name: (@Composable () -> String) = { stringResource(R.string.ai_f_smaller) }
    override val about: (@Composable () -> String) = { stringResource(R.string.ai_f_smaller_note) }

    const val SERVER_FLAG = "makeSmaller"

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(SERVER_FLAG)

    override fun settings(server: ServerConfig) = listOf(aiSection(id, R.string.ai_f_smaller, order = 20, words = R.string.nat_find_smaller) { AiSwitch(this, stringResource(R.string.ai_f_smaller_note)) })

    @Composable
    override fun SubtasksButton(task: Task) = SplitButton(task)
}
