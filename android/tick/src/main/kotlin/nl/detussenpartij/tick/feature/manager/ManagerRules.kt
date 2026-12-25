package nl.detussenpartij.tick.feature.manager

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.review.ReviewData
import nl.detussenpartij.tick.core.review.TaskInReview
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.logic.Review
import nl.detussenpartij.tick.logic.ReviewAge
import nl.detussenpartij.tick.logic.ReviewPrefs
import nl.detussenpartij.tick.logic.ReviewRound
import java.time.Instant

/** A text of the app with what goes into its `{…}` places; such a value can be a text of the app itself. */
internal data class Words(@param:StringRes val id: Int, val args: List<Any> = emptyList())

internal fun Context.text(words: Words): String = getString(words.id, *words.args.map { if (it is Words) text(it) else it }.toTypedArray())

/**
 * A list on the start page of Tidy up (`listRow` in public/manager.js).
 *
 * @property id the fixed id the server knows the list by; null for a list that only exists on this phone yet, which
 *   cannot be left alone before it is saved.
 * @property old how many of its tasks are old, also when the list is left alone.
 * @property included Tidy up looks at this list.
 */
@Immutable
internal data class ListLine(val name: String, val id: String?, val old: Int, val included: Boolean)

/**
 * The start page of Tidy up (`buildPage`).
 *
 * @property stale the ids of the old tasks, the one seen longest ago first: the cards of a round, in order.
 */
@Immutable
internal data class ManagerPage(val stale: List<String>, val newDays: Int, val seenDays: Int, val lists: List<ListLine>)

/** A card of the round (`showCard`): the task, its list, how long it was not looked at and the start of its notes. */
@Immutable
internal data class Card(val id: String, val title: String, val list: String, val age: ReviewAge, val notes: String?)

/** What Tidy up shows, worked out without a screen. The rule for what is old is `Review` in `:logic` (public/review.js). */
internal object ManagerRules {
    fun page(open: List<Task>, lists: List<TaskList>, prefs: ReviewPrefs, now: Instant): ManagerPage {
        val tasks = open.map { TaskInReview(it, now) }
        val skipped = ReviewData.skipped(lists)
        // Per list without regard to what is left alone: the row says what including it would bring.
        val perList = Review.staleTasks(tasks, prefs, emptySet(), now).groupingBy { it.list }.eachCount()
        return ManagerPage(
            stale = Review.staleTasks(tasks, prefs, skipped, now).map { it.id },
            newDays = prefs.newDays,
            seenDays = prefs.seenDays,
            lists = lists.map { ListLine(it.name, it.id, perList[it.name] ?: 0, it.name !in skipped) },
        )
    }

    fun card(task: Task, now: Instant): Card =
        Card(task.id, task.title, task.list, ReviewRound.age(Review.staleDays(TaskInReview(task, now), now)), ReviewRound.excerpt(task.description))

    /** Where "Move to top" puts [task] among the open tasks (`topOf`); null when it is the highest already. */
    fun top(task: Task, open: List<Task>, now: Instant): Double? =
        Review.topOf(TaskInReview(task, now), open.map { TaskInReview(it, now) }).takeIf { it != task.position }
}

/** The sentences of Tidy up that depend on a number or on how something ended. */
internal object ManagerText {
    fun count(n: Int): Words = if (n == 1) Words(R.string.mgr_count_one) else Words(R.string.mgr_count, listOf(n))

    /** "Not looked at for 4 months" (`ageText`). */
    fun age(age: ReviewAge): Words = when (age.unit) {
        ReviewAge.Unit.DAYS -> if (age.n == 1L) Words(R.string.mgr_age_days_one) else Words(R.string.mgr_age_days, listOf(age.n))
        ReviewAge.Unit.WEEKS -> if (age.n == 1L) Words(R.string.mgr_age_weeks_one) else Words(R.string.mgr_age_weeks, listOf(age.n))
        ReviewAge.Unit.MONTHS -> if (age.n == 1L) Words(R.string.mgr_age_months_one) else Words(R.string.mgr_age_months, listOf(age.n))
    }

    /** A number of days that is not one (`saveDays`). */
    val INVALID = Words(R.string.set_save_failed, listOf(Words(R.string.err_invalid_review_days)))

    /**
     * What the app says after saving a number of days. A server that takes settings from the web app only (it refuses
     * the app's key) gets its own plain sentence.
     */
    fun saved(res: Online): Words = when (res) {
        is Online.Ok -> Words(R.string.set_saved)
        else -> failed(res) ?: Words(R.string.set_saved)
    }

    /** Why a change that needs the server did not happen; null when it did. */
    fun failed(res: Online): Words? = when (res) {
        is Online.Ok -> null
        Online.Offline -> Words(R.string.set_save_failed, listOf(Words(R.string.set_online_only)))
        is Online.Refused -> if (res.key == "err.forbidden") Words(R.string.nat_web_only) else Words(R.string.set_save_failed, listOf(res.message?.takeIf { it.isNotBlank() } ?: res.key.orEmpty()))
    }
}

/**
 * Tidy up's view of the data: the phone's own tasks and lists and the settings, turned into the start page on a
 * background thread, again every minute (a task grows old while the app is open). Works without a connection.
 */
internal class ManagerData(repo: TickRepository, clock: () -> Long = System::currentTimeMillis, work: CoroutineDispatcher = Dispatchers.Default) {
    private val minutes: Flow<Long> = flow {
        while (true) {
            val now = clock()
            emit(now)
            delay(60_000 - now % 60_000 + 50)
        }
    }

    val page: Flow<ManagerPage> = combine(repo.openTasks, repo.lists, repo.review.settings, minutes) { open, lists, settings, now ->
        ManagerRules.page(open, lists, settings.review, Instant.ofEpochMilli(now))
    }.distinctUntilChanged().flowOn(work)
}

@Composable
internal fun rememberManagerData(): ManagerData {
    val repo = LocalRepository.current
    val clock = LocalClock.current
    val work = LocalWorkDispatcher.current
    return remember(repo, clock, work) { ManagerData(repo, clock, work) }
}
