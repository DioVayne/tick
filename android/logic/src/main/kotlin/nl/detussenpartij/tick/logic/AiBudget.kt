package nl.detussenpartij.tick.logic

import kotlin.math.floor
import kotlin.math.min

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

    /** How much of the budget of today is used, as the app says it: a percentage, never a number of tokens. */
    sealed interface Used {
        /** A whole number from 0 to 100; 100 only when it is all used, or more than that. */
        data class Percent(val n: Int) : Used

        /** Something, but less than 1%. */
        data object Little : Used

        /** The server gives no budget to compare with. */
        data object NoLimit : Used
    }

    /** What [Used] says for this many [used] tokens. */
    fun used(used: Double, budget: Double): Used = when {
        budget <= 0 -> Used.NoLimit
        used <= 0 -> Used.Percent(0)
        used >= budget -> Used.Percent(100)
        used / budget < 0.01 -> Used.Little
        else -> Used.Percent(floor(used / budget * 100).toInt().coerceAtMost(99))
    }
}
