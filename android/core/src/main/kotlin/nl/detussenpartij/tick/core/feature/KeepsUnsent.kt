package nl.detussenpartij.tick.core.feature

import android.content.Context
import androidx.annotation.StringRes
import nl.detussenpartij.tick.core.data.TickRepository

/**
 * Something of a person that is only on this phone, besides the changes in the outbox: [count] of [what], a text with
 * room for the number ("photos (%1$s)"). Never what is in it: whoever reads this may be somebody else.
 */
data class Unsent(val count: Int, @param:StringRes val what: Int)

/**
 * A feature whose object implements this next to [Feature] keeps something of the person on the phone that the server
 * does not have, besides the changes in the outbox: a photo that was not sent, a task that was typed and not added.
 * Logging out throws it away, and so does another person logging in, also after the server ended the login: both ask
 * first, and the question says it. Every feature that has one is asked, also one that is switched off: what it kept
 * is still there.
 */
interface KeepsUnsent {
    /**
     * What is on the phone now, of whoever is logged in or, when nobody is, of whoever was last: with nobody logged in
     * it must be told as well. Null: nothing. Called on a background thread, while a login waits for it.
     */
    suspend fun unsent(context: Context, repo: TickRepository): Unsent?

    companion object {
        /** What all of [features] keep, the same things of two features as one. */
        suspend fun all(features: List<KeepsUnsent>, context: Context, repo: TickRepository): List<Unsent> =
            features.mapNotNull { it.unsent(context, repo) }.filter { it.count > 0 }.groupBy { it.what }.map { (what, of) -> Unsent(of.sumOf { it.count }, what) }
    }
}
