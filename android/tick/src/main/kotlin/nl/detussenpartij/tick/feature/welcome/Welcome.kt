package nl.detussenpartij.tick.feature.welcome

import android.content.Context
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.PhoneChecks
import nl.detussenpartij.tick.PhoneFacts
import java.security.MessageDigest

/**
 * The rules of the walk past the permissions: which steps it has and which is next. Pure, so they can be tested
 * without a phone.
 */
internal object Welcome {
    /** What the walk asks about, of everything "What the phone must allow" lists: what most features lean on. */
    private val ASKED = setOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS, PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS, PhoneCheck.BATTERY)

    /**
     * The steps: what a feature that is on needs and the phone does not allow yet, in the order of "Tick on this
     * phone". A feature that is off (or not in this build) asks for nothing; empty when nothing is missing.
     */
    fun steps(enabled: Set<String>, playStore: Boolean, facts: PhoneFacts): List<PhoneCheck> =
        PhoneChecks.rows(enabled, playStore, facts).filter { !it.ok && it.check in ASKED }.map { it.check }

    /**
     * The step to show, from [from] on: the first that still has something to ask. What was given meanwhile is
     * passed over, and so is "all the time" while location itself is not given (the phone would refuse it).
     * `steps.size` when the walk is over.
     */
    fun next(steps: List<PhoneCheck>, from: Int, facts: PhoneFacts): Int =
        (from.coerceAtLeast(0) until steps.size).firstOrNull { waits(steps[it], facts, facts.location) } ?: steps.size

    private fun waits(check: PhoneCheck, facts: PhoneFacts, location: Boolean): Boolean =
        !PhoneChecks.ok(check, facts) && (check != PhoneCheck.LOCATION_ALWAYS || location)

    /**
     * "Step 3 of 4" for the step [at], counted in what is really asked: the number is that of the steps [shown] up to
     * now (their places in [steps]), and the total has those that can still come after it. So what is passed over is
     * no step: after location was skipped, 3 of 5 is followed by 4 of 4.
     */
    fun count(steps: List<PhoneCheck>, shown: Collection<Int>, at: Int, facts: PhoneFacts): Pair<Int, Int> {
        val number = (shown + at).distinct().count { it <= at }
        // While location is still to be answered, "all the time" may follow.
        val location = facts.location || steps.indexOf(PhoneCheck.LOCATION) >= at
        return number to number + (at + 1 until steps.size).count { waits(steps[it], facts, location) }
    }

    /** What the phone remembers of an account that had its walk: not who it is, only a mark of it. */
    fun mark(base: String, userId: String): String =
        MessageDigest.getInstance("SHA-256").digest("$base\n$userId".toByteArray()).take(8).joinToString("") { "%02x".format(it) }
}

/**
 * What the phone remembers about the walk. A walk is due after a login ([arm], called when the data of an account
 * was just removed from the phone: that is a logout, and the moment before every new login), and once per account:
 * after "Done", "Skip all" or going back it never comes again for that account ([done]).
 */
internal class WelcomeStore(context: Context) {
    private val app = context.applicationContext
    private val prefs by lazy { app.getSharedPreferences("tick-welcome", Context.MODE_PRIVATE) }

    fun arm() {
        prefs.edit().putBoolean(ARMED, true).apply()
    }

    /** Is the walk due for the account with this [mark]? Reads the disk: not on the main thread. */
    fun due(mark: String): Boolean = prefs.getBoolean(ARMED, false) && mark !in walked()

    /** The account with this [mark] had its walk (or needed none). */
    fun done(mark: String) {
        // The marks of the last few accounts are kept; an account from long ago may get its walk once more.
        val kept = (walked() - mark).toList().takeLast(KEEP - 1) + mark
        prefs.edit().putBoolean(ARMED, false).putString(WALKED, kept.joinToString(",")).apply()
    }

    private fun walked(): List<String> = prefs.getString(WALKED, null).orEmpty().split(',').filter { it.isNotEmpty() }

    private companion object {
        const val ARMED = "armed"
        const val WALKED = "walked"
        const val KEEP = 8
    }
}
