package nl.detussenpartij.tick.core.data

import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.StoreTx

/**
 * Did this account ever have a task (`state.firstUse` and `state.tipOpenTask` in public/store.js)? A new account gets a
 * tip for its first task and then one about reminders; a list that somebody emptied gets the party. Kept with the
 * account's data ([Meta.FIRST_USE]), so it goes with them at a logout.
 */
enum class FirstUse(internal val kept: String?) {
    /** The server did not say yet: nothing is claimed about the account. */
    UNKNOWN(null),

    /** The server answered, and there is no task, open or done. */
    BEGINNER("new"),

    /** The first task was made on this phone: the tip that a task can be opened, until one was. */
    TIP("tip"),

    KNOWN("known"),
    ;

    companion object {
        fun of(kept: String?): FirstUse = entries.firstOrNull { it.kept == kept } ?: UNKNOWN

        internal fun of(tx: StoreTx): FirstUse = of(tx.meta(Meta.FIRST_USE))

        private fun StoreTx.keep(use: FirstUse) = setMeta(Meta.FIRST_USE, use.kept)

        /** After the open tasks came in, and with [done] the done ones too: only both together say that there is nothing. */
        internal fun synced(tx: StoreTx, done: Boolean) {
            val was = of(tx)
            if (was != UNKNOWN && was != BEGINNER) return
            when {
                tx.allTasks().isNotEmpty() -> tx.keep(KNOWN)
                was == UNKNOWN && done -> tx.keep(BEGINNER)
            }
        }

        /** A task is made on this phone. */
        internal fun added(tx: StoreTx) = when (of(tx)) {
            BEGINNER -> tx.keep(TIP)
            UNKNOWN -> tx.keep(KNOWN)
            TIP, KNOWN -> Unit
        }

        /** The list of the app before this one was taken over. */
        internal fun known(tx: StoreTx) = tx.keep(KNOWN)

        /** A task was opened: the tip has done its work. */
        internal fun opened(tx: StoreTx) {
            if (of(tx) == TIP) tx.keep(KNOWN)
        }
    }
}
