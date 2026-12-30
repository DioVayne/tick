package nl.detussenpartij.tick.feature.aimanager

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.ai.TidyFront
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.logic.AiSort
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.feature.ai.AiSwitch
import nl.detussenpartij.tick.feature.manager.tidyOn
import nl.detussenpartij.tick.feature.ai.aiSection

/**
 * Tidy up with the help of the AI (test feature "aimanager", public/aimanager.js). Tidy up (feature `manager`) then
 * starts with the question "What do you have room for right now?": a few small jobs, one big task, or tasks nobody
 * understands any more, each with how many there are, and "Just everything" for the ordinary round. A round of one kind
 * has its own help: do it now, split it into steps, or a clearer title.
 *
 * What is small and big follows from how long the tasks take ([AiSort]). The server estimates that a portion at a time,
 * for as long as the question is open; steps are only thought of after a tap, titles when the card of an unclear task
 * opens. When the budget of the day is used up it says so and everything else goes on.
 *
 * Only on a Tick whose server says so for this person ([SERVER_FLAG]: the test feature is listed, there is AI, no demo).
 */
object AiManagerFeature : Feature, TidyFront {
    override val id = "aimanager"
    override val name: (@Composable () -> String) = { stringResource(R.string.ai_f_manager) }
    override val about: (@Composable () -> String) = { stringResource(R.string.ai_f_manager_note) }

    override val needsLine: (@Composable () -> String?) = { needsTidy() }

    /** It is a part of Tidy up: without that there is nothing for it to do. */
    @Composable
    private fun needsTidy(): String? = if (tidyOn()) null else stringResource(R.string.nat_ai_needs_tidy)

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag(SERVER_FLAG)

    override fun settings(server: ServerConfig) = listOf(aiSection(id, R.string.ai_f_manager, order = 40, words = R.string.nat_find_aimanager) { AiSwitch(this, stringResource(R.string.ai_f_manager_note), rests = needsTidy()) })

    @Composable
    override fun title(): String = stringResource(R.string.aim_title)

    @Composable
    override fun Front(startAll: () -> Unit, settings: @Composable () -> Unit) = AskScreen(startAll, settings)

    /** The round of one kind stands in the page of Tidy up, as the ordinary one; its argument is the kind. */
    override fun destinations() = listOf(
        Destination(
            id = ROUND,
            label = { stringResource(R.string.mgr_round) },
            within = Dest.MANAGER,
            noBar = true,
            undoBar = true,
            fresh = true,
            content = { arg -> KindRound(AiSort.Kind.entries.firstOrNull { it.name == arg } ?: AiSort.Kind.SMALL) },
            backTo = { stringResource(R.string.mgr_back_card) },
        ),
    )

    const val SERVER_FLAG = "aiManager"
    const val ROUND = "aimanager-round"
}
