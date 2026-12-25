package nl.detussenpartij.tick.core.taskedit

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The texts of the timeline of a task, as resource ids: `:core` has no strings of its own. The app fills them in
 * once, from the keys of public/i18n.js (the same keys public/composer.js and public/detail.js use).
 */
@Immutable
class TaskEditTexts(
    /** `add.when`: "Remind me…", while no time is set. */
    @param:StringRes val remind: Int,
    /** `add.when_set`: "Remind me", in front of the time. */
    @param:StringRes val remindSet: Int,
    /** `when.title`: what a screen reader says when the reminder picker appears. */
    @param:StringRes val remindTitle: Int,
    /** `quickdate.note`: "from your text", behind a time found in the title. */
    @param:StringRes val fromText: Int,
    /** `today.add_note`: "for today", behind the time a task made on Today gets. */
    @param:StringRes val forToday: Int,
    /** `quickdate.ignore`. */
    @param:StringRes val ignore: Int,
    /** `detail.clear`. */
    @param:StringRes val clear: Int,
    /** `detail.remove_reminder`: what Clear on the reminder is called for a screen reader. */
    @param:StringRes val removeReminder: Int,
    /** `detail.snooze_hour`: "Remind me in 1 hour". */
    @param:StringRes val snoozeHour: Int,
    /** `detail.add_cal`: "Add to calendar". */
    @param:StringRes val addCalendar: Int,
    /** `add.repeat`: "Repeat". */
    @param:StringRes val repeat: Int,
    /** `add.in`: "In", in front of the list. */
    @param:StringRes val inList: Int,
    /** `add.list`: "List". */
    @param:StringRes val list: Int,
    /** `lists.pick`: "Choose a list". */
    @param:StringRes val pickList: Int,
    /** `detail.follows_parent`: behind the list of a subtask. */
    @param:StringRes val followsParent: Int,
    /** `add.description`: "Description". */
    @param:StringRes val description: Int,
    /** `add.subtasks`: "Subtasks". */
    @param:StringRes val subtasks: Int,
    /** `add.subtasks_one` and `add.subtasks_many` ({n}). */
    @param:StringRes val subtasksOne: Int,
    @param:StringRes val subtasksMany: Int,
)

/** The texts of the timeline; the app provides them next to the theme. */
val LocalTaskEditTexts = staticCompositionLocalOf<TaskEditTexts> { error("no TaskEditTexts: the shell provides them") }
