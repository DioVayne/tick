package nl.detussenpartij.tick.core.sync

import nl.detussenpartij.tick.core.model.IsoTime
import java.time.Instant
import java.time.ZoneId
import nl.detussenpartij.tick.logic.Repeat as RepeatRules

/**
 * The repeat rules of `:logic` (the port of public/repeat.js) as the [RepeatEngine] of the data layer: a repeating task
 * that is ticked moves on to its next time on the phone at once, without waiting for the server.
 *
 * Null when the rhythm has ended, and also for a rule or start this version cannot read: the task then shows as done
 * until the server's answer puts it right (the change that is sent is the same either way).
 */
object LogicRepeatEngine : RepeatEngine {
    override fun next(rule: String, start: String, afterMs: Long, zone: ZoneId): String? {
        val from = IsoTime.parse(start) ?: return null
        return try {
            RepeatRules.nextOccurrence(rule, from, Instant.ofEpochMilli(afterMs), zone)?.let(IsoTime::format)
        } catch (_: Exception) {
            null
        }
    }
}
