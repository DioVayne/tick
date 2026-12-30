package nl.detussenpartij.tick.feature.manager

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.ServerText
import nl.detussenpartij.tick.Words
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.review.ReviewData
import nl.detussenpartij.tick.core.review.TaskInReview
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.logic.Review
import nl.detussenpartij.tick.logic.ReviewAge
import nl.detussenpartij.tick.logic.ReviewPrefs
import nl.detussenpartij.tick.logic.ReviewRound
import nl.detussenpartij.tick.minutes
import java.time.Instant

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

/** A card of the round (`showCard`): the task, its list and how long it was not looked at. */
@Immutable
internal data class Card(val id: String, val title: String, val list: String, val age: ReviewAge)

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
        Card(task.id, task.title, task.list, ReviewRound.age(Review.staleDays(TaskInReview(task, now), now)))

    /** Where "Move to top" puts [task] among the open tasks (`topOf`); null when it is the highest already. */
    fun top(task: Task, open: List<Task>, now: Instant): Double? =
        Review.topOf(TaskInReview(task, now), open.map { TaskInReview(it, now) }).takeIf { it != task.position }
}

/**
 * The one switch of Tidy up in Settings: it is on for the whole account ([account]) and on this phone ([phone], the
 * feature), and only works when both are on.
 */
@Immutable
internal data class TidySwitch(val account: Boolean, val phone: Boolean, val gate: SettingsGate) {
    val on: Boolean get() = account && phone

    /** Can it be moved now? The account only with the server; only the phone still to be switched on always. */
    val free: Boolean get() = gate == SettingsGate.OPEN || (account && !phone)

    /** Must the account be changed for [want]? Off is for the account; what is off on this phone alone needs only the phone. */
    fun asksAccount(want: Boolean): Boolean = if (want) !account else true

    /** Must the feature be switched on on this phone for [want], once the account is right? */
    fun asksPhone(want: Boolean): Boolean = want && !phone
}

/** The sentences of Tidy up that depend on a number or on how something ended. */
internal object ManagerText {
    fun count(n: Int): Words = if (n == 1) Words(R.string.mgr_count_one) else Words(R.string.mgr_count, listOf(n))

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
        is Online.Refused -> if (res.key == "err.forbidden") Words(R.string.nat_web_only) else Words(R.string.set_save_failed, listOf(ServerText.reason(res.error, ::Words)))
    }
}

/**
 * Tidy up's view of the data: the phone's own tasks and lists and the settings, turned into the start page on a
 * background thread, again every minute (a task grows old while the app is open). Works without a connection.
 */
internal class ManagerData(repo: TickRepository, clock: () -> Long = System::currentTimeMillis, work: CoroutineDispatcher = Dispatchers.Default) {
    val page: Flow<ManagerPage> = combine(repo.openTasks, repo.lists, repo.review.settings, minutes(clock)) { open, lists, settings, now ->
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
