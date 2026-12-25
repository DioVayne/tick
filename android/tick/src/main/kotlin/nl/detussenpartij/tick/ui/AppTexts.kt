package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.tasklist.TaskTexts

/** The app's texts for the parts `:core` draws (it has no texts of its own): see [TaskTexts]. */
object AppTexts {
    val task = TaskTexts(
        check = R.string.render_check_named,
        undoNamed = R.string.render_undo_named,
        reopenNamed = R.string.render_reopen_named,
        undo = R.string.render_cancel,
        moreDone = R.string.render_more_done,
        late = R.string.today_late_short,
        subsProgress = R.string.render_subs_progress,
        pinned = R.string.nat_pinned,
        star = R.string.today_star,
        openList = R.string.render_open_list,
        repeats = R.string.nat_repeats,
    )
}
