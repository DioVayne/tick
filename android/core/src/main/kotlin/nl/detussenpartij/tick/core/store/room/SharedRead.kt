package nl.detussenpartij.tick.core.store.room

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One thing the database holds (the open tasks, a named value), read once for everybody who follows it: after a change
 * the first to look reads it, on [io], and the others get what that one found. Nobody looks: nothing is read.
 *
 * What was found is only given to somebody who comes later while nothing changed since. So who writes and then looks
 * always sees what was written, and after a login that ended nobody gets to see what was there before.
 *
 * @param read reads it; it gets what was found last, or null, to use again what is still the same.
 */
internal class SharedRead<T>(private val io: CoroutineDispatcher, private val read: (before: T?) -> T) {
    private class Found<T>(val change: Long, val value: T)

    // The number of the last change: every follower waits for the next one.
    private val changes = MutableStateFlow(0L)
    private val one = Mutex()
    private var last: Found<T>? = null

    /** The value now, and again after every change that made it another one. */
    val flow: Flow<T> = changes.map(::at).distinctUntilChanged().flowOn(io)

    /** It was written. Call it when that is really in the database: after the transaction. */
    fun changed() = changes.update { it + 1 }

    /** Nothing of what was found stays in memory: the account is gone. */
    suspend fun forget() = one.withLock { last = null }

    // The value as it was at [change] or later.
    private suspend fun at(change: Long): T = one.withLock {
        val found = last?.takeIf { it.change >= change } ?: run {
            // Taken before the reading: what is written meanwhile counts as a next change.
            val now = changes.value
            val before = last
            val value = read(before?.value)
            // The very same one when nothing differs: everybody then compares it in no time.
            Found(now, if (before != null && before.value == value) before.value else value).also { last = it }
        }
        found.value
    }
}
