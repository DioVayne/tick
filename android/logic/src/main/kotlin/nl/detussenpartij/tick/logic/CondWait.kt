package nl.detussenpartij.tick.logic

import java.time.Instant

/**
 * Combining conditions ("Only when all match"): a port of public/condwait.js.
 *
 * A task whose time has passed but that still waits for a place or a Home Assistant trigger is not overdue: its time
 * means "from". The server sets `cond_wait` for as long as that is the case.
 */
object CondWait {
    /** Does a task with this `cond_wait` flag and reminder time still wait for the rest at [now]? (`waits`) */
    fun waits(condWait: Boolean, remindAt: Instant?, now: Instant): Boolean =
        condWait && remindAt != null && !remindAt.isAfter(now)
}
