package nl.detussenpartij.tick.feature.tasks

import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.logic.Today
import nl.detussenpartij.tick.logic.WallClock
import java.time.Instant
import java.time.ZoneId

/** What the sheet for a new task starts with, and what it saves (as the composer of the web app, public/composer.js). */
internal object AddDefaults {
    /** The list a new task goes to: the list on the screen, otherwise Inbox. */
    fun list(view: TaskView): String = view.addList

    /** Does a new task get a time without being asked? Only on Today: without one it would leave the screen at once. */
    fun timed(view: TaskView): Boolean = view == TaskView.Today

    /** The time such a task gets: today, the next whole hour (never past 23:59), in Tick's time zone. */
    fun time(now: Instant, zone: ZoneId): Instant = WallClock.pickedToInstant(Today.defaultTime(now, zone), zone)

    /** The title as it is saved, or null when there is nothing to save. */
    fun title(typed: String): String? = typed.trim().takeIf { it.isNotEmpty() }
}
