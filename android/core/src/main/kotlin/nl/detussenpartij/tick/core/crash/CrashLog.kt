package nl.detussenpartij.tick.core.crash

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The [CrashRecorder] for the screens: what was kept of the last time the app stopped, read on a background thread
 * at the start, and the screen that is open now.
 *
 * @param scope where the disk is read and written; never the main thread.
 */
class CrashLog(private val recorder: CrashRecorder, private val scope: CoroutineScope) {
    /**
     * @property loaded the disk has been read: until then nobody knows whether there is a report.
     * @property report the report to offer, or null: there is none, or it was dismissed.
     * @property avoid the app stopped twice in a row with this screen open ([CrashRecorder.screen]): this start opens
     *   another one. Null: an ordinary start. Stays as it is for the whole run, also after "Dismiss".
     */
    data class State(val loaded: Boolean = false, val report: CrashReport? = null, val avoid: String? = null) {
        val safeStart: Boolean get() = avoid != null
    }

    private val kept = MutableStateFlow(State())
    val state: StateFlow<State> = kept

    init {
        scope.launch {
            val report = recorder.started()
            kept.value = State(loaded = true, report = report, avoid = report?.screen?.takeIf { recorder.safeStart(report) })
        }
    }

    /** The screen that is open now: an id of the app, see [CrashRecorder.screen]. */
    fun screen(id: String) {
        recorder.screen = id
    }

    /** The person has seen the report: it is thrown away. */
    fun dismiss() {
        kept.update { it.copy(report = null) }
        scope.launch { recorder.dismiss() }
    }

    /** The details of an error a screen caught, for its own "Copy details". */
    fun describe(error: Throwable): String = recorder.describe(error)
}

/** The app's [CrashLog]; null in a preview or a test without one. */
val LocalCrashLog = staticCompositionLocalOf<CrashLog?> { null }
