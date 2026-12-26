package nl.detussenpartij.tick.core.feature

import android.content.Context
import nl.detussenpartij.tick.core.data.TickRepository

/**
 * A feature whose object implements this next to [Feature] keeps something of the person on the phone that the server
 * does not have, besides the changes in the outbox: a photo that was not sent. Logging out throws it away, so the
 * question before that says it. Every feature that has one is asked, also one that is switched off: what it kept is
 * still there.
 */
interface KeepsUnsent {
    /** What would be lost for whoever is logged in now, as a sentence of the feature's own; null: nothing. */
    suspend fun unsent(context: Context, repo: TickRepository): String?
}
