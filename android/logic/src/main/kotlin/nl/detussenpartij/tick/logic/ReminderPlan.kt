package nl.detussenpartij.tick.logic

import java.time.Duration
import java.time.Instant

/**
 * What the reminder planner needs to know about a task.
 *
 * @property notified the server says it has sent this reminder (`notified`).
 * @property gated the time is a gate and not a reminder of its own: the task waits for more conditions
 *   (`conditions: "all"` or `cond_wait`, see `src/condall.ts`). The server sends no time reminder for it either.
 * @property turn for a repeating task: which time of the rhythm it is on (`repeat.at`).
 */
data class ReminderTask(
    val id: String,
    val remindAt: Instant?,
    val done: Boolean = false,
    val deleted: Boolean = false,
    val notified: Boolean = false,
    val gated: Boolean = false,
    val turn: Instant? = null,
)

/**
 * Reminders the phone shows by itself, without the server: which are due now, and when the one alarm for the next
 * one must go off. Pure: the caller passes the tasks, the moment and what was shown before.
 *
 * It follows the server's rule for a time reminder (`runReminders` in `src/push.ts`): an open task that is not in the
 * trash, has a reminder time that has come, and is not waiting for other conditions. Subtasks and tasks shared with
 * you count like any other, as on the server. Two things are the phone's own:
 *
 * - **No doubles.** A reminder is one task at one time: [key]. What was shown goes into a small list ([shown]); the
 *   same key is never shown twice, whether it comes from the alarm or from a push of the server, and also not after
 *   the notification was swiped away. A new time (snooze, the next round of a repeating task, a changed date) is a
 *   new key.
 * - **Late, but not ancient.** The phone may be off or the alarm late. A reminder the server has not sent yet
 *   (`notified` false) is always shown, as the server would. `notified` does not mean that anyone heard it: the server
 *   also sets it when it gave up after a quarter of an hour. So one with `notified` is still shown on this phone up to
 *   [MISSED] after its time: rather twice than never. Not after that, and only [LATE] for what passed before this
 *   phone began to remind (a new login): that does not ring for everything of the past day.
 */
object ReminderPlan {
    /**
     * How long after its time a reminder with `notified` is still shown when it passed before this phone began to
     * remind (the server's own push keeps an hour, `DEFAULT_TTL`).
     */
    val LATE: Duration = Duration.ofHours(1)

    /** The same for a reminder whose time came while this phone was reminding: it was out of reach and missed it. */
    val MISSED: Duration = Duration.ofHours(24)

    /** How long a shown reminder is remembered after its time, when its task no longer has that time. */
    val KEEP: Duration = Duration.ofDays(7)

    /** The list of shown reminders never grows past this; the oldest go first. */
    const val MAX_SHOWN = 400

    /** One reminder: this task at this time. */
    fun key(taskId: String, remindAt: Instant): String = "$taskId|${remindAt.toEpochMilli()}"

    /**
     * @property due the reminders to show now, earliest first.
     * @property next when to wake up for the next reminder, or null when nothing is planned: then no alarm is set.
     */
    data class Plan(val due: List<ReminderTask>, val next: Instant?)

    /** A reminder of this task can exist at all: open, not in the trash, has a time and that time is not a gate. */
    fun reminds(t: ReminderTask): Boolean = !t.done && !t.deleted && t.remindAt != null && !t.gated

    /**
     * [t] is to be shown at [now]; [shown] holds the keys shown before. [since] is when this phone began to remind (the
     * first sync of this login, or later when reminders were off), or null when that is not known.
     */
    fun isDue(t: ReminderTask, now: Instant, shown: Set<String>, since: Instant? = null): Boolean {
        val at = t.remindAt ?: return false
        if (!reminds(t) || at > now || key(t.id, at) in shown) return false
        val limit = if (since != null && at >= since) MISSED else LATE
        return !t.notified || Duration.between(at, now) <= limit
    }

    fun plan(tasks: Collection<ReminderTask>, now: Instant, shown: Set<String>, since: Instant? = null): Plan {
        val due = tasks.filter { isDue(it, now, shown, since) }.sortedWith(compareBy<ReminderTask> { it.remindAt }.thenBy { it.id })
        val next = tasks.asSequence()
            .filter { reminds(it) }
            .mapNotNull { t -> t.remindAt?.takeIf { it > now && key(t.id, it) !in shown } }
            .minOrNull()
        return Plan(due, next)
    }

    /**
     * The shown list without what is no longer needed. An entry stays while its task still has that time (so an old
     * reminder of a task that is still open never rings again) or while it is younger than [KEEP]; and never more than
     * [MAX_SHOWN], the oldest first out. [shown] maps a [key] to the time of that reminder in milliseconds.
     */
    fun prune(shown: Map<String, Long>, tasks: Collection<ReminderTask>, now: Instant): Map<String, Long> {
        val current = tasks.mapNotNullTo(HashSet()) { t -> t.remindAt?.takeIf { reminds(t) }?.let { key(t.id, it) } }
        val oldest = now.minus(KEEP).toEpochMilli()
        val kept = shown.filter { (k, at) -> k in current || at >= oldest }
        if (kept.size <= MAX_SHOWN) return kept
        return kept.entries.sortedByDescending { it.value }.take(MAX_SHOWN).associate { it.key to it.value }
    }

    /**
     * Is a reminder that is on the screen out of date? A port of `staleNote` (`public/push.js`): the task is no
     * longer open (ticked, deleted), or its reminder moved to another time. That the server meanwhile marked it as
     * sent is not a reason. On top of that: a repeating task that moved on, for what has no time of its own (a trigger).
     *
     * @param remindAt the time the notification was for, or null when it has none (then only "no longer open" counts).
     * @param task the task as the phone has it now, or null when it does not have it.
     * @param synced the phone fetched the tasks after the notification was shown. A task the phone does not know is
     *   only then really gone; before that it may be a task made elsewhere a moment ago.
     * @param turn the time of the rhythm the notification is about, or null. Only a task that is on a later one makes it
     *   old: the phone's copy may still be behind the server that sent it.
     */
    fun stale(remindAt: Instant?, task: ReminderTask?, synced: Boolean, turn: Instant? = null): Boolean {
        if (task == null) return synced
        if (task.done || task.deleted) return true
        if (turn != null && task.turn != null && task.turn > turn) return true
        return remindAt != null && task.remindAt != remindAt
    }
}
