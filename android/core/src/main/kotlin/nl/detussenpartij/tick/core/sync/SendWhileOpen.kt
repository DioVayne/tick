package nl.detussenpartij.tick.core.sync

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * What could not be sent goes out soon after the server is back, for as long as a screen of the app is on show. A
 * connection that comes back is reported by Android ([SyncTriggers]); a server that comes back is not, so then the
 * only way is to try again: after [SyncEngine.OPEN_MS], and less often when the server keeps giving errors
 * ([SyncEngine.againIn] decides). Nothing runs when nothing waits, when no round failed, or when no screen is on show.
 *
 * Call [start] once, on the main thread and before [SyncTriggers.start], so its first round knows that the app is open.
 *
 * @param pause waits so many ms (a test moves its clock instead).
 */
class SendWhileOpen(
    private val app: Application,
    private val engine: SyncEngine,
    private val scope: CoroutineScope,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    // Only touched on the main thread (the callbacks).
    private var started = 0
    private var watch: Job? = null

    fun start() {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (started++ > 0) return
                engine.inFront = true
                watch = scope.launch {
                    // Back in the app is a reason to try at once.
                    scope.launch { engine.retry(soon = true) }
                    watch()
                }
            }

            override fun onActivityStopped(activity: Activity) {
                if (started == 0 || --started > 0) return
                engine.inFront = false
                watch?.cancel()
                watch = null
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private suspend fun watch() {
        val waits = engine.state.map { it.waiting > 0 }.distinctUntilChanged()
        combine(waits, engine.troubled) { waiting, trouble -> trouble.takeIf { waiting } }.collectLatest { trouble ->
            if (trouble == null) return@collectLatest
            while (true) {
                pause(engine.againIn().coerceAtLeast(MIN_MS))
                // In the scope of the app: a round that is on its way ends, also when the app is left meanwhile.
                scope.launch { engine.retry() }.join()
            }
        }
    }

    private companion object {
        /** Never faster than this, whatever the clock does. */
        const val MIN_MS = 1_000L
    }
}
