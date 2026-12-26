package nl.detussenpartij.tick

import android.content.Context
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.feature.Unsent

/**
 * What the app says about what is only on this phone: how many of what, never what is in it. The person who reads it
 * at a login may be somebody else.
 */
object UnsentText {
    /** "changes (2), photos (1)": the [changes] that were not sent and what features keep; empty when there is nothing. */
    fun what(context: Context, changes: Int, besides: List<Unsent>): String =
        (listOf(Unsent(changes, R.string.nat_unsent_changes)) + besides).filter { it.count > 0 }.joinToString(", ") { context.getString(it.what, it.count.toString()) }

    /** What is asked before a login of somebody else throws it away. */
    @JvmStatic
    fun lose(context: Context, question: LoginResult.WouldLose): String =
        context.getString(if (question.sure) R.string.nat_lose_other else R.string.nat_lose_unknown, what(context, question.unsent, question.besides))
}
