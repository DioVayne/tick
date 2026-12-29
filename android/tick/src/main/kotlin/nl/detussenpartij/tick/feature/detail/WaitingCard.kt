package nl.detussenpartij.tick.feature.detail

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.RefusedRows
import nl.detussenpartij.tick.WaitingRows
import nl.detussenpartij.tick.core.design.CardHeading
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.taskedit.PanelCard
import nl.detussenpartij.tick.refusedFor
import nl.detussenpartij.tick.waitingFor

/**
 * "Not sent yet": everything that was chosen when the task was made and that the server does not have yet (people, Home
 * Assistant triggers, files), each with why it waits and a cross that takes that one thing back. It asks every feature,
 * also one that is switched off or not on this Tick (any more): what waits is sent all the same. So it does not stand in
 * the lines of those features, which may not be there. It follows the phone's store: what was sent leaves it.
 *
 * Files that were added to the task later are not here but in its block Attachments, where they were added; unless that
 * block is not there ([waitingFor]).
 *
 * A person or a trigger that could not be done stands here too, as a warning, until it is taken away ([refusedFor]). With
 * nothing else the heading says so: "Did not work".
 */
@Composable
internal fun WaitingCard(task: Task) {
    val shown = waitingFor(task)
    val refused = refusedFor(task)
    if (shown.isEmpty() && refused.isEmpty()) return
    CardHeading(stringResource(if (shown.isEmpty()) R.string.nat_later_refused else R.string.nat_att_not_sent))
    PanelCard {
        RefusedRows(task, refused)
        WaitingRows(task, shown)
    }
}
