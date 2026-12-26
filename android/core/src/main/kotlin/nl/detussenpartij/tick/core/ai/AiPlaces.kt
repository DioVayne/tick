package nl.detussenpartij.tick.core.ai

import androidx.compose.runtime.Composable
import nl.detussenpartij.tick.core.model.Task

/**
 * A feature with a button in the heading "Subtasks" of a task that is open (its object implements this next to
 * `Feature`): "Split with AI" of the feature `makesmaller`. The panel asks for it only where a subtask can be added.
 */
interface SubtasksButton {
    @Composable
    fun SubtasksButton(task: Task)
}

/**
 * A feature with a front page of its own for Tidy up (its object implements this next to `Feature`): `aimanager`,
 * which first asks what there is room for. While it is on, the screen of the feature `manager` shows this page in
 * place of its own.
 */
interface TidyFront {
    /** What the screen is called while this is its front page. */
    @Composable
    fun title(): String

    /**
     * @param startAll starts the ordinary round, over all old tasks.
     * @param settings after how many days a task is old, and which lists Tidy up looks at.
     */
    @Composable
    fun Front(startAll: () -> Unit, settings: @Composable () -> Unit)
}
