package nl.detussenpartij.tick.core.taskedit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Something the person started on a screen that needs an answer first (inviting someone, emptying the trash). It
 * finishes whatever happens to the screen meanwhile: it runs in [LocalEditScope], not with the composition. When the
 * phone is turned, the screen that is drawn then knows that it is still going on ([busy]) and gets the answer; when
 * the screen was closed, the one who started it still hears of the answer, so it can be said in a message.
 *
 * Get it with [rememberErrand]. Everything here happens on the main thread.
 *
 * @param H what of the screen the answer is for: its states, its way to close.
 */
class Errand<H : Any> internal constructor(private val key: String, private val here: H, private val scope: CoroutineScope, private val asksScreen: Boolean) {
    /** Still going on: the buttons rest. Also true for a screen that was drawn again since. */
    val busy: Boolean get() = key in running

    /** What was given to [run] as `about`, for as long as it goes on: which one of a list it is, the value that is being saved. */
    val about: Any? get() = running[key].takeIf { it !== NOTHING }

    /**
     * Does [work], unless it is going on already, and gives [done] the answer with the screen as it is then. `shown`
     * is false when that screen is closed (or covered): `here` is then the one this was started on, whose states
     * nobody sees any more, and what has to be said belongs in a message. [about]: see [Errand.about].
     */
    fun <T> run(work: suspend () -> T, about: Any? = null, done: (answer: T, here: H, shown: Boolean) -> Unit) {
        if (busy) return
        running[key] = about ?: NOTHING
        scope.launch {
            val answer: T
            try {
                answer = work()
                // While the phone turns there is no screen for a moment.
                var waited = 0L
                while (asksScreen && key !in shown && waited < TURNING_MS) {
                    delay(STEP_MS)
                    waited += STEP_MS
                }
            } finally {
                running.remove(key)
            }
            @Suppress("UNCHECKED_CAST")
            val now = shown[key] as H?
            done(answer, now ?: here, now != null)
        }
    }

    internal companion object {
        const val TURNING_MS = 500L
        private const val STEP_MS = 50L
        private val NOTHING = Any()
        private val running = mutableStateMapOf<String, Any>()
        val shown = HashMap<String, Any>()
    }
}

/**
 * The [Errand] of this screen under [key]: the same after a rotation, and different from that of another thing (put
 * the id of what it is about in it). [here] makes, once, what the answer needs of the screen.
 */
@Composable
fun <H : Any> rememberErrand(key: String, here: () -> H): Errand<H> {
    val scope = LocalEditScope.current
    val screen = remember(key) { here() }
    DisposableEffect(key, screen) {
        Errand.shown[key] = screen
        onDispose { if (Errand.shown[key] === screen) Errand.shown.remove(key) }
    }
    return remember(key, screen, scope) { Errand(key, screen, scope, asksScreen = true) }
}

/** An [Errand] whose answer is a message and nothing else: the screen has no part in it. */
@Composable
fun rememberErrand(key: String): Errand<Unit> {
    val scope = LocalEditScope.current
    return remember(key, scope) { Errand(key, Unit, scope, asksScreen = false) }
}
