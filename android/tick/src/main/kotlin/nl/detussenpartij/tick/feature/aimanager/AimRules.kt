package nl.detussenpartij.tick.feature.aimanager

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import nl.detussenpartij.tick.core.ai.Sorting
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.review.ReviewData
import nl.detussenpartij.tick.core.review.TaskInReview
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.logic.AiSort
import nl.detussenpartij.tick.logic.Review
import nl.detussenpartij.tick.minutes
import java.time.Instant

/** The old tasks of this moment, the one seen longest ago first, and how far the AI is with them. */
@Immutable
internal data class OldTasks(val tasks: List<Task>, val sorting: Sorting?) {
    val unclear: Set<String> get() = sorting?.unclear.orEmpty()
    val rest: Boolean get() = sorting?.rest == true
}

/**
 * What the front page shows (`drawAsk`): nothing to do, the big button while Tick is still sorting (or there is no
 * kind yet), or the question.
 */
@Immutable
internal data class Ask(val mode: Mode, val counts: AiSort.Counts, val rest: Boolean, val total: Int, val done: Int, val sorting: Boolean) {
    enum class Mode { EMPTY, START, ASK }

    companion object {
        fun of(old: OldTasks): Ask {
            val counts = AiSort.count(old.tasks, old.unclear)
            val s = old.sorting
            val sorting = s != null && !s.rest && s.left > 0
            val mode = if (old.tasks.isEmpty()) Mode.EMPTY else if (sorting || counts.present.isEmpty()) Mode.START else Mode.ASK
            return Ask(mode, counts, old.rest, s?.total ?: 0, s?.done ?: 0, sorting)
        }
    }
}

/**
 * A round over the old tasks of one kind (`startKind`, `next`, `handled`): one card at a time, a moment of rest after
 * every [PAUSE_AFTER] and when there are no more.
 *
 * @property passed the tasks that had their card already: each comes once.
 * @property current the task of the card.
 * @property now what is being done in "You are working on": the task itself or its first step.
 * @property steps the steps the AI thought of stand in place of the card.
 * @property asked the titles for this card were asked for.
 * @property clear it is clear what has to be done: the ordinary choices.
 */
@Immutable
internal data class KindOfRound(
    val view: View = View.START,
    val handled: Int = 0,
    val passed: Set<String> = emptySet(),
    val current: String? = null,
    val now: Doing? = null,
    val steps: Boolean = false,
    val asked: Boolean = false,
    val clear: Boolean = false,
) {
    /** [OUT]: there are no more; [NONE]: there never was one, back to the question. */
    enum class View { START, CARD, NOW, PAUSE, OUT, NONE }

    data class Doing(val id: String, val title: String)

    /** The next task of [kind]. */
    fun next(old: OldTasks, kind: AiSort.Kind): KindOfRound {
        val task = old.tasks.firstOrNull { it.id !in passed && AiSort.kind(it, old.unclear) == kind }
            ?: return KindOfRound(if (handled == 0) View.NONE else View.OUT, handled, passed)
        return KindOfRound(View.CARD, handled, passed + task.id, task.id)
    }

    /** The task of the card has had its turn. */
    fun handled(old: OldTasks, kind: AiSort.Kind): KindOfRound {
        val on = KindOfRound(View.PAUSE, handled + 1, passed)
        return if (on.handled % PAUSE_AFTER == 0) on else on.next(old, kind)
    }

    companion object {
        const val PAUSE_AFTER = 5

        /** Keeps the round across a rotation and the system stopping the app. */
        val Keeper: Saver<KindOfRound, Any> = Saver(
            save = { r ->
                ArrayList<Any?>().apply {
                    add(r.view.name); add(r.handled); add(r.current); add(r.now?.id); add(r.now?.title); add(r.steps); add(r.asked); add(r.clear)
                    addAll(r.passed)
                }
            },
            restore = { saved ->
                val all = saved as List<*>
                KindOfRound(
                    view = View.valueOf(all[0] as String),
                    handled = all[1] as Int,
                    passed = all.drop(8).mapTo(LinkedHashSet()) { it as String },
                    current = all[2] as String?,
                    now = (all[3] as String?)?.let { Doing(it, all[4] as String) },
                    steps = all[5] as Boolean,
                    asked = all[6] as Boolean,
                    clear = all[7] as Boolean,
                )
            },
        )
    }
}

/** The old tasks of the phone with what the AI said about them, worked out on a background thread; without a connection too. */
internal class OldTaskData(repo: TickRepository, clock: () -> Long = System::currentTimeMillis, work: CoroutineDispatcher = Dispatchers.Default) {
    val old: Flow<OldTasks> = combine(repo.openTasks, repo.lists, repo.review.settings, minutes(clock), repo.ai.sorting) { open, lists, settings, now, sorting ->
        val at = Instant.ofEpochMilli(now)
        OldTasks(Review.staleTasks(open.map { TaskInReview(it, at) }, settings.review, ReviewData.skipped(lists), at).map { it.task }, sorting)
    }.distinctUntilChanged().flowOn(work)
}

@Composable
internal fun rememberOldTasks(): OldTaskData {
    val repo = LocalRepository.current
    val clock = LocalClock.current
    val work = LocalWorkDispatcher.current
    return remember(repo, clock, work) { OldTaskData(repo, clock, work) }
}
