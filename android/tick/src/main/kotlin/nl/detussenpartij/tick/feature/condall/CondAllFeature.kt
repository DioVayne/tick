package nl.detussenpartij.tick.feature.condall

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.taskedit.ChainsTimeline
import nl.detussenpartij.tick.core.taskedit.TimelineChain

/**
 * "Combining conditions" (public/condall.js): a task with a time and a place, a time and a Home Assistant trigger,
 * or a place and a trigger notifies for each of them ("or"), or once when everything fits ("and"). The feature ties
 * the conditions together in the detail panel (the word between them, the sentence under them, the question behind
 * the word).
 *
 * The phone's part ("only when everything fits" with a place) is the copied code of the old app (`CondAll`,
 * `CondAllAlarm`); it follows the tasks the sync brings and needs nothing from this feature. That a task whose time
 * has passed reads "from 18:00 · waiting for Station" (or "waiting for trigger") instead of late is built into the
 * task row itself, so it also holds without this feature.
 *
 * Every current Tick has the routes (an older one answers 404 and then nothing shows), and there is nothing to
 * switch: without two kinds of conditions on a task the feature draws nothing.
 */
object CondAllFeature : Feature, ChainsTimeline {
    override val id = "condall"
    override val name: (@Composable () -> String) = { stringResource(R.string.nat_name_condall) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_condall) }

    override val userSwitchable: Boolean get() = false

    @Composable
    override fun chain(task: Task, readOnly: Boolean): TimelineChain? = condChain(task, readOnly)
}
