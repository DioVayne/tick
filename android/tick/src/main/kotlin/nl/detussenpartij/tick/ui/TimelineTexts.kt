package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.taskedit.TaskEditTexts

/** The texts of the timeline of a task (`core/taskedit`), from the keys of public/i18n.js. */
object TimelineTexts {
    val edit = TaskEditTexts(
        remind = R.string.add_when,
        remindSet = R.string.add_when_set,
        remindTitle = R.string.when_title,
        fromText = R.string.quickdate_note,
        forToday = R.string.today_add_note,
        ignore = R.string.quickdate_ignore,
        clear = R.string.detail_clear,
        removeReminder = R.string.detail_remove_reminder,
        snoozeHour = R.string.detail_snooze_hour,
        addCalendar = R.string.detail_add_cal,
        repeat = R.string.add_repeat,
        inList = R.string.add_in,
        list = R.string.add_list,
        pickList = R.string.lists_pick,
        followsParent = R.string.detail_follows_parent,
        description = R.string.add_description,
        subtasks = R.string.add_subtasks,
        subtasksOne = R.string.add_subtasks_one,
        subtasksMany = R.string.add_subtasks_many,
    )
}
