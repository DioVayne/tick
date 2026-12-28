package nl.detussenpartij.tick.core.takeover

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta

/**
 * Keeps the way back to the app before this one open (docs/switch-over.md): what that app would read when it is
 * installed over this one, in its own file and form. The login, the widgets and the place alerts are the same data in
 * both apps; this leaves the changes that wait (those that app can send, [OldApp.sends]) and the open tasks.
 *
 * The queue follows within seconds ([SETTLE_MS]; what is sent by then is never written), the list with it and every 15
 * minutes: it is one large text, and that app fetches it anew anyway. Sending a change twice does no harm: the server
 * knows a new task by its id and a tick by its number.
 *
 * To be removed, with the old data, once nobody goes back any more.
 */
internal class WayBack(
    context: Context,
    private val store: LocalStore,
    private val sessions: Sessions,
    private val settled: () -> Boolean,
) {
    private val prefs: SharedPreferences by lazy { context.applicationContext.getSharedPreferences(OldApp.FILE, Context.MODE_PRIVATE) }

    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope) {
        scope.launch { store.outbox().debounce(SETTLE_MS).collect { leave(list = false) } }
    }

    /** Writes the queue when it is another one, and the list with it; with [list] the list in any case. */
    suspend fun leave(list: Boolean) {
        val mark = sessions.current() ?: return
        store.read { tx ->
            val account = mark.account
            // Not before the takeover: what stands there may be the only copy.
            if (account == null || !settled()) return@read
            val ops = tx.ops().filter(OldApp::sends)
            val queue = OldApp.outbox(ops)
            val sync = tx.meta(Meta.LAST_SYNC)?.toLongOrNull()
            // Nothing was ever fetched: there is no list to leave.
            if (sync == null || (!list && queue == OldApp.text(prefs, OldApp.OUTBOX))) return@read
            val cache = OldApp.cache(tx.allTasks().filter { !it.done && !it.deleted })
            if (queue == OldApp.text(prefs, OldApp.OUTBOX) && cache == OldApp.text(prefs, OldApp.CACHE)) return@read
            val left = OldApp.Left(OldApp.mark(account, queue), ops.associate { OldApp.key(it) to it.seq })
            // In one step: a list without its queue, or a queue without its mark, would be taken for the old app's own.
            mark.ifLive {
                prefs.edit().putString(OldApp.OUTBOX, queue).putString(OldApp.CACHE, cache).putLong(OldApp.LAST_SYNC, sync)
                    .putString(OldApp.LEFT, left.text()).commit()
            }
        }
    }

    companion object {
        const val SETTLE_MS = 2_000L
    }
}
