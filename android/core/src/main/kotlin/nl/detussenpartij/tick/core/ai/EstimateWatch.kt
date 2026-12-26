package nl.detussenpartij.tick.core.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.sync.SyncRound
import nl.detussenpartij.tick.logic.TaskDuration

/**
 * Fetches the tasks once more a moment after a change the server estimates a duration for (`watchEstimates` in
 * public/store.js): it does that with AI in the background, after it answered the change. For the feature `aiduration`,
 * while it is on. Asks nothing of the AI itself.
 *
 * @param fetch one light round of the sync.
 */
class EstimateWatch(private val scope: CoroutineScope, private val waitMs: Long = WAIT_MS, private val fetch: suspend () -> Unit) {
    private var waiting: Job? = null

    /** A round of the sync ended: when it brought such a change, look again in [WAIT_MS], counted from the last one. */
    @Synchronized
    fun afterRound(round: SyncRound) {
        if (round.sent.none(::estimated)) return
        waiting?.cancel()
        waiting = scope.launch {
            delay(waitMs)
            fetch()
        }
    }

    @Synchronized
    fun stop() {
        waiting?.cancel()
        waiting = null
    }

    companion object {
        /** So long the AI takes at most, most of the time (`ESTIMATE_WAIT_MS`). */
        const val WAIT_MS = 6_000L

        /** Does the server estimate anew after this change: a new task, another title, or "Let AI estimate again"? */
        fun estimated(op: OutboxOp): Boolean = when (op.type) {
            OpType.CREATE -> true
            OpType.UPDATE -> op.bodyJson.let { "title" in it || it[TaskDuration.MINUTES] is JsonNull }
            else -> false
        }
    }
}
