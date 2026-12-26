package nl.detussenpartij.tick.logic

import java.time.Duration
import java.time.Instant
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToLong

/** What a person may use of the AI per day (public/aifeatures.js): all AI features share one budget, counted in tokens. */
object AiBudget {
    /** From this share on the bar is orange, never red (`WARN_AT`). */
    const val WARN_AT = 0.85

    /** A question only says how much is left when it is less than this share (`SAY_LEFT_BELOW`). */
    const val SAY_LEFT_BELOW = 0.25

    /** The percentage in "You have 12% of today's AI budget left."; null while there is plenty, or when the answer does not say (`aiLeftText`). */
    fun leftPercent(left: Double?, budget: Double?): Int? {
        if (left == null || budget == null || budget <= 0 || left / budget >= SAY_LEFT_BELOW) return null
        return floor(left / budget * 100).toInt().coerceAtLeast(0)
    }

    /** How full the bar is, from 0 to 1 (`usageBar`). */
    fun share(used: Double, budget: Double): Double = if (budget > 0) min(1.0, used / budget) else 1.0

    /** In how many hours the budget is full again; 0 when that is within the hour (`resetText`). */
    fun hoursUntil(reset: Instant, now: Instant): Long = (Duration.between(now, reset).toMillis() / 3_600_000.0).roundToLong().coerceAtLeast(0)
}
