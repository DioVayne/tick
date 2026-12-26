package nl.detussenpartij.tick.core.taskedit

import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import java.time.Instant

/** A button of a [Step]: Clear, Ignore, "Remind me in 1 hour". [says] is what a screen reader calls it. */
data class StepAction(val id: String, val label: String, val says: String = label) {
    companion object {
        const val CLEAR = "clear"
        const val IGNORE = "ignore"
        const val SNOOZE = "snooze"
    }
}

/**
 * One line of the timeline of a task, as `step()` in public/steps.js draws it: an icon, and a sentence of a quiet
 * [lead] ("Remind me"), a [value] that stands out ("Fri, 11 Jan, 15:00") and a small [note] ("from your text").
 *
 * @property kind which line: one of the names below, the `kind` of steps.js. It decides the icon and the colour.
 * @property order the place in the timeline, see [TimelineOrder].
 * @property on something is chosen: the icon and the value get the colour of the line.
 * @property past the time has gone by: the value is red.
 * @property opens a tap on the line opens its picker; false for a line that only tells (the list of a subtask, a
 *   line of a completed task).
 * @property actions the buttons at the end of the line.
 * @property pills buttons on a line of their own under the sentence.
 */
data class Step(
    val kind: String,
    val order: Int,
    val on: Boolean,
    val lead: String,
    val value: String? = null,
    val note: String? = null,
    val past: Boolean = false,
    val opens: Boolean = true,
    val actions: List<StepAction> = emptyList(),
    val pills: List<StepAction> = emptyList(),
) {
    /** The whole sentence as one text: what a screen reader says, and what a test reads. */
    val sentence: String get() = listOfNotNull(lead.takeIf { it.isNotEmpty() }, value).joinToString(" ") + note?.let { " · $it" }.orEmpty()

    companion object {
        const val WHEN = "when"
        const val CALENDAR = "addcal"
        const val REPEAT = "repeat"
        const val LIST = "list"
        const val NOTES = "note"
        const val SUBTASKS = "subs"
    }
}

/**
 * The words of the timeline in the language of the screen.
 *
 * @param string the text of a resource with its variables filled in, in the order `tools/i18n-android.mjs` numbers
 *   them.
 */
class TimelineText(private val texts: TaskEditTexts, private val string: (id: Int, args: Array<out Any>) -> String) {
    private fun t(id: Int, vararg args: Any): String = string(id, args)

    val remind: String get() = t(texts.remind)
    val remindSet: String get() = t(texts.remindSet)
    val fromText: String get() = t(texts.fromText)
    val forToday: String get() = t(texts.forToday)
    val ignore: String get() = t(texts.ignore)
    val clear: String get() = t(texts.clear)
    val removeReminder: String get() = t(texts.removeReminder)
    val snoozeHour: String get() = t(texts.snoozeHour)
    val addCalendar: String get() = t(texts.addCalendar)
    val repeat: String get() = t(texts.repeat)
    val inList: String get() = t(texts.inList)
    val list: String get() = t(texts.list)
    val followsParent: String get() = t(texts.followsParent)
    val description: String get() = t(texts.description)
    val subtasks: String get() = t(texts.subtasks)

    /** "1 subtask", "3 subtasks". */
    fun subtasks(n: Int): String = if (n == 1) t(texts.subtasksOne) else t(texts.subtasksMany, n.toString())

    /** Clear, called by what it clears for a screen reader ("Clear: Repeat"). */
    fun clear(what: String): StepAction = StepAction(StepAction.CLEAR, clear, "$clear: $what")
}

/** How the timeline writes a moment and a rhythm; the screens pass the app's own formats in. */
class TimelineFormats(
    /** A moment in full ("Fri, 11 Jan, 15:00"). */
    val time: (Instant) -> String,
    /** "during Dentist" for a moment that falls in an appointment of a linked calendar, else null (`duringNote` in steps.js). */
    val during: (Instant) -> String? = { null },
    /** A repeat rule that started at [Instant] in words ("Every week on Fri"), or null for a rule Tick does not know. */
    val rhythm: (rule: String, start: Instant) -> String?,
)

/** A line of the timeline that is drawn: a built-in [Step], or the [TimelineLine] of a feature. */
sealed interface TimelineEntry {
    val order: Int

    data class Built(val step: Step) : TimelineEntry {
        override val order: Int get() = step.order
    }

    class Added(val line: TimelineLine) : TimelineEntry {
        override val order: Int get() = line.order
    }
}

/**
 * Which lines the timeline of a task has, in which order and with which sentences: a port of `draw` in
 * public/composer.js and of `drawRail` in public/detail.js, for the lines every task has. The lines of features
 * (place, Home Assistant, sharing, attachments) come from `Feature.timelineLines()` and are put in between by
 * [merge].
 */
object Timelines {
    /**
     * The timeline of a new task. While nothing is picked "Remind me…", "Repeat" and "In <list>"; a time found in the
     * title (or the time a task gets on Today) is shown as a suggestion with Ignore; the lines for the notes and the
     * subtasks are there once "Description, subtasks…" was tapped ([ComposerDraft.more]).
     *
     * @param guess the suggestion for the reminder ([ComposerRules.guess]), or null.
     * @param defaultList the list a task goes to when none is picked.
     */
    fun composer(draft: ComposerDraft, guess: Guess?, defaultList: String, now: Instant, words: TimelineText, formats: TimelineFormats): List<Step> {
        val steps = ArrayList<Step>()
        steps += if (guess != null) {
            Step(
                Step.WHEN, TimelineOrder.WHEN, on = true, lead = words.remindSet, value = formats.time(guess.at),
                note = if (guess.today) words.forToday else words.fromText,
                actions = listOf(StepAction(StepAction.IGNORE, words.ignore)),
            )
        } else {
            val at = draft.remind
            Step(
                Step.WHEN, TimelineOrder.WHEN, on = at != null, lead = if (at != null) words.remindSet else words.remind, value = at?.let(formats.time),
                note = at?.let(formats.during),
                actions = if (at != null) listOf(StepAction(StepAction.CLEAR, words.clear, words.removeReminder)) else emptyList(),
            )
        }
        val rule = draft.repeat
        steps += Step(
            Step.REPEAT, TimelineOrder.REPEAT, on = rule != null, lead = if (rule != null) "" else words.repeat,
            value = rule?.let { formats.rhythm(it, draft.remind ?: now) ?: it },
            actions = if (rule != null) listOf(words.clear(words.repeat)) else emptyList(),
        )
        val list = draft.list ?: defaultList
        steps += Step(
            Step.LIST, TimelineOrder.LIST, on = list != defaultList, lead = words.inList, value = list,
            // Picking the list of the screen again is the same as picking none (ComposerState.pickList).
            actions = if (draft.list != null && list != defaultList) listOf(words.clear(words.list)) else emptyList(),
        )
        if (draft.more) {
            val text = draft.description.trim()
            steps += Step(
                Step.NOTES, TimelineOrder.NOTES, on = text.isNotEmpty(), lead = if (text.isNotEmpty()) "" else words.description,
                value = text.takeIf { it.isNotEmpty() }?.lineSequence()?.first(),
                actions = if (text.isNotEmpty()) listOf(words.clear(words.description)) else emptyList(),
            )
            val n = draft.subtasks.size
            steps += Step(
                Step.SUBTASKS, TimelineOrder.SUBTASKS, on = n > 0, lead = if (n > 0) "" else words.subtasks, value = if (n > 0) words.subtasks(n) else null,
                actions = if (n > 0) listOf(words.clear(words.subtasks)) else emptyList(),
            )
        }
        return steps
    }

    /**
     * The lines of a task that exists, as the card on top of the detail panel shows them. A completed task (or one in
     * the trash) only shows what it had, and nothing can be changed. The notes and the subtasks are sections of
     * their own there, not lines.
     *
     * @param closed nothing can be changed: the task is completed or in the trash, or it was ticked a moment ago.
     */
    fun detail(task: Task, now: Instant, words: TimelineText, formats: TimelineFormats, closed: Boolean = task.done || task.deleted): List<Step> {
        val steps = ArrayList<Step>()
        val at = task.remindAt
        val past = at != null && at.isBefore(now) && !closed
        if (!(closed && at == null)) {
            steps += Step(
                Step.WHEN, TimelineOrder.WHEN, on = at != null, lead = if (at != null) words.remindSet else words.remind, value = at?.let(formats.time),
                note = at?.takeIf { !closed && !past }?.let(formats.during),
                // A task that waits for its place too (cond_wait) is not late.
                past = past && !task.condWait, opens = !closed,
                actions = if (closed || at == null) emptyList() else listOf(StepAction(StepAction.CLEAR, words.clear, words.removeReminder)),
                pills = if (past && !task.condWait) listOf(StepAction(StepAction.SNOOZE, words.snoozeHour)) else emptyList(),
            )
        }
        if (!closed && at != null) steps += Step(Step.CALENDAR, TimelineOrder.CALENDAR, on = false, lead = words.addCalendar)
        // A subtask does not repeat.
        val repeat = task.repeat
        if (task.parentId == null && !(closed && repeat == null)) {
            steps += Step(
                Step.REPEAT, TimelineOrder.REPEAT, on = repeat != null, lead = if (repeat != null) "" else words.repeat,
                value = repeat?.let { r -> IsoTime.parse(r.start)?.let { formats.rhythm(r.rule, it) } ?: r.rule },
                opens = !closed,
                actions = if (closed || repeat == null) emptyList() else listOf(words.clear(words.repeat)),
            )
        }
        // A subtask is in the list of its parent.
        val sub = task.parentId != null
        steps += Step(
            Step.LIST, TimelineOrder.LIST, on = false, lead = words.inList, value = task.list,
            note = if (sub) words.followsParent else null, opens = !sub && !closed,
        )
        return steps
    }

    /**
     * The built-in lines and the lines of the enabled features as one timeline, by their place ([TimelineOrder]); at
     * the same place a built-in line comes first, and lines of features keep the order they were given in.
     */
    fun merge(steps: List<Step>, lines: List<TimelineLine>): List<TimelineEntry> =
        (steps.map { TimelineEntry.Built(it) } + lines.map { TimelineEntry.Added(it) }).sortedBy { it.order }
}
