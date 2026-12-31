package nl.detussenpartij.tick.core.sync

import android.content.Context
import kotlinx.coroutines.CancellationException
import nl.detussenpartij.tick.core.store.OutboxOp
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A round of the sync that has ended.
 *
 * @property result how it ended; only [SyncResult.Ok] means the phone has what the server has.
 * @property parts what the round was asked to fetch (a round that only sent changes has [Parts.NONE]).
 * @property startedAt when the round began (ms).
 * @property sent the changes of this phone the server took in this round.
 */
data class SyncRound(val result: SyncResult, val parts: Parts, val startedAt: Long, val sent: List<OutboxOp> = emptyList())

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
     * How an account's data went from the phone.
     *
     * @property mayReturn the server ended the login, nobody chose to: the same person may log in again and then finds
     *   what was not sent yet. What the person typed or chose here (a draft, which calendars go along) stays for that;
     *   it goes when somebody else logs in, which is said with another round of the hooks.
     * @property taken found at the takeover from the app before this one (`core/takeover`): somebody else logged in there
     *   after a return to it. Only what this app itself kept is of the person before. What both apps use (the file `tick`,
     *   the places at Android, the widgets) that app emptied itself, and it is the new person's already: it stays.
     */
    class Wiped(val mayReturn: Boolean, val taken: Boolean = false)

    /**
     * The data of an account has just been removed from the phone: logout, a key the server no longer takes, or
     * another login. What a feature keeps about that account (and what it registered with the system for it) must go
     * too; [Wiped] says how it went. Called on a background thread; it may be the one that is opening the database, so
     * a hook does not wait for a task or another answer of the store, nor for a thread that does.
     */
    val accountWiped = CopyOnWriteArrayList<Wiped.(Context) -> Unit>()

    /**
     * The same person logged in again: the data of the account stayed, its key is a new one. What the server knew of
     * this phone by the old key it has to hear again. Called on a background thread.
     */
    val keyReplaced = CopyOnWriteArrayList<(Context) -> Unit>()

    /** Somebody logged in (the same person or another one): what [accountWiped] stopped may start again. Called on a background thread. */
    val loggedIn = CopyOnWriteArrayList<(Context) -> Unit>()

    /**
     * This app came in the place of the one before it, and took over what that one kept (docs/switch-over.md): what a
     * feature does once for the person who had that app. May run twice when the app is ended right then. Called on a
     * background thread while the database is opened: do not read tasks here.
     */
    val takenOver = CopyOnWriteArrayList<(Context) -> Unit>()

    fun runTakenOver(context: Context) = now(takenOver) { it(context) }

    suspend fun runAfterSync(context: Context, round: SyncRound) = each(afterSync) { it(context, round) }

    suspend fun runAfterPeriodic(context: Context) = each(afterPeriodic) { it(context) }

    fun runAppFront(context: Context) = now(appFront) { it(context) }

    fun runAccountWiped(context: Context, mayReturn: Boolean = false, taken: Boolean = false) {
        val how = Wiped(mayReturn, taken)
        now(accountWiped) { it(how, context) }
    }

    fun runKeyReplaced(context: Context) = now(keyReplaced) { it(context) }

    fun runLoggedIn(context: Context) = now(loggedIn) { it(context) }

    private fun <T> now(hooks: List<T>, run: (T) -> Unit) {
        for (hook in hooks) {
            try {
                run(hook)
            } catch (_: Exception) {
                // one feature's work must not keep the others from theirs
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
