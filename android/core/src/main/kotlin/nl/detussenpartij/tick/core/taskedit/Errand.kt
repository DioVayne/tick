package nl.detussenpartij.tick.core.taskedit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.account.SessionMark
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Something the person started on a screen that needs an answer first (inviting someone, emptying the trash). It
 * finishes whatever happens to the screen meanwhile: it runs in [LocalEditScope], not with the composition. When the
 * phone is turned, the screen that is drawn then knows that it is still going on ([busy]) and gets the answer; when
 * the screen was closed, the one who started it still hears of the answer, so it can be said in a message.
 *
 * It is for the login it was started under (the scope of the screens is pinned to that, see [ForLogin]): when that ends
 * meanwhile, nobody hears of the answer any more, and an errand of the same name of whoever logs in next has nothing to
 * do with it. Logging in and out is another matter, see [rememberLoginErrand].
 *
 * Get it with [rememberErrand]. Everything here happens on the main thread.
 *
 * @param H what of the screen the answer is for: its states, its way to close.
 */
class Errand<H : Any> internal constructor(private val key: String, private val here: H, private val scope: CoroutineScope, private val asksScreen: Boolean, private val changesLogin: Boolean = false) {
    private val mine: Mine get() = Mine(scope.coroutineContext[SessionMark], key)

    /** Still going on: the buttons rest. Also true for a screen that was drawn again since. */
    val busy: Boolean get() = mine in running

    /** What was given to [run] as `about`, for as long as it goes on: which one of a list it is, the value that is being saved. */
    val about: Any? get() = running[mine].takeIf { it !== NOTHING }

    /**
     * Does [work], unless it is going on already, and gives [done] the answer with the screen as it is then. `shown`
     * is false when that screen is closed (or covered): `here` is then the one this was started on, whose states
     * nobody sees any more, and what has to be said belongs in a message. [about]: see [Errand.about].
     */
    fun <T> run(work: suspend () -> T, about: Any? = null, done: (answer: T, here: H, shown: Boolean) -> Unit) {
        val mine = mine
        if (mine in running) return
        running[mine] = about ?: NOTHING
        // Without a mark for what changes the login: it is not work for the one that ends by it.
        val on = if (changesLogin) (scope as? LoginScope)?.app ?: scope else scope
        on.launch(mine.mark.takeUnless { changesLogin } ?: EmptyCoroutineContext) {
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
                running.remove(mine)
            }
            if (!changesLogin && mine.mark?.live == false) return@launch
            @Suppress("UNCHECKED_CAST")
            val now = shown[key] as H?
            done(answer, now ?: here, now != null)
        }
    }

    internal companion object {
        const val TURNING_MS = 500L
        private const val STEP_MS = 50L
        private val NOTHING = Any()
        private val running = mutableStateMapOf<Mine, Any>()
        val shown = HashMap<String, Any>()
    }

    /** An errand by its name, of one login. */
    internal data class Mine(val mark: SessionMark?, val key: String)
}

/**
 * The [Errand] of this screen under [key]: the same after a rotation, and different from that of another thing (put
 * the id of what it is about in it). [here] makes, once, what the answer needs of the screen.
 */
@Composable
fun <H : Any> rememberErrand(key: String, here: () -> H): Errand<H> = rememberErrand(key, changesLogin = false, here)

@Composable
private fun <H : Any> rememberErrand(key: String, changesLogin: Boolean, here: () -> H): Errand<H> {
    val scope = LocalEditScope.current
    val screen = remember(key) { here() }
    DisposableEffect(key, screen) {
        Errand.shown[key] = screen
        onDispose { if (Errand.shown[key] === screen) Errand.shown.remove(key) }
    }
    return remember(key, screen, scope) { Errand(key, screen, scope, asksScreen = true, changesLogin = changesLogin) }
}

/**
 * An [Errand] that changes who is logged in: logging in and logging out. It is not pinned to the login it was started
 * under, which may be over because of it, and its answer always comes: `done` hears that somebody else is there now,
 * and why it did not work also when the server ended the old login meanwhile.
 */
@Composable
fun <H : Any> rememberLoginErrand(key: String, here: () -> H): Errand<H> = rememberErrand(key, changesLogin = true, here)

/** An [Errand] whose answer is a message and nothing else: the screen has no part in it. */
@Composable
fun rememberErrand(key: String): Errand<Unit> {
    val scope = LocalEditScope.current
    return remember(key, scope) { Errand(key, Unit, scope, asksScreen = false) }
}
