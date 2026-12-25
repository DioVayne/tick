package nl.detussenpartij.tick.core.sync

import android.content.Context
import kotlinx.coroutines.CancellationException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A round of the sync that has ended.
 *
 * @property result how it ended; only [SyncResult.Ok] means the phone has what the server has.
 * @property parts what the round was asked to fetch (a round that only sent changes has [Parts.NONE]).
 * @property startedAt when the round began (ms).
 */
data class SyncRound(val result: SyncResult, val parts: Parts, val startedAt: Long)

/**
 * Work that features hang on the data layer. The lists are static on purpose: a feature adds its work when the app's
 * list of features is made, which happens in every start of the process, also one without a screen (the 15-minute
 * job, a restart of the phone, a geofence). A feature's `start` is only called once a screen is up, so work that must
 * also follow a background sync belongs here; it checks itself whether its feature is on.
 *
 * Every hook gets the application context. A hook that throws does not stop the others, nor the sync.
 */
object SyncHooks {
    /**
     * After every round of the sync that ran, whatever its result, before `SyncEngine.sync` returns to the caller
     * that ran it. A hook may change tasks through the repository; it should not take long (a refresh by the user
     * waits for it).
     */
    val afterSync = CopyOnWriteArrayList<suspend (Context, SyncRound) -> Unit>()

    /**
     * After the round of the 15-minute job, while the job still holds the process awake: for work that may take a
     * while and that only makes sense in the background (a location check).
     */
    val afterPeriodic = CopyOnWriteArrayList<suspend (Context) -> Unit>()

    /**
     * The app came to the front, every time (also after a moment in the phone's settings, and without a connection).
     * Called on the main thread: a hook hands its work to a thread of its own.
     */
    val appFront = CopyOnWriteArrayList<(Context) -> Unit>()

    /**
     * The data of an account has just been removed from the phone: logout, a key the server no longer takes, or
     * another login. What a feature keeps about that account (and what it registered with the system for it) must go
     * too. Called on a background thread.
     */
    val accountWiped = CopyOnWriteArrayList<(Context) -> Unit>()

    suspend fun runAfterSync(context: Context, round: SyncRound) = each(afterSync) { it(context, round) }

    suspend fun runAfterPeriodic(context: Context) = each(afterPeriodic) { it(context) }

    fun runAppFront(context: Context) = each(appFront, context)

    fun runAccountWiped(context: Context) = each(accountWiped, context)

    private fun each(hooks: List<(Context) -> Unit>, context: Context) {
        for (hook in hooks) {
            try {
                hook(context)
            } catch (_: Exception) {
                // one feature's trouble must not keep the others from their work
            }
        }
    }

    private suspend fun <T> each(hooks: List<T>, run: suspend (T) -> Unit) {
        for (hook in hooks) {
            try {
                run(hook)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // a hook's own trouble: the sync and the other hooks go on
            }
        }
    }
}
