package nl.detussenpartij.tick.core.design

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * How the app looks, as the user set it on this phone (Settings → Display). For now the theme; text size, spacing and
 * the colour theme come here too. Changing a value redraws the app at once.
 */
interface LookStore {
    val mode: StateFlow<ThemeMode>
    fun setMode(mode: ThemeMode)
}

/** A [LookStore] in memory: for tests and screenshots. */
class MemoryLookStore(mode: ThemeMode = ThemeMode.Auto) : LookStore {
    private val state = MutableStateFlow(mode)
    override val mode: StateFlow<ThemeMode> = state
    override fun setMode(mode: ThemeMode) {
        state.value = mode
    }
}

/**
 * [LookStore] in the SharedPreferences file [FILE]. Creating it does not wait for the disk: the file is read on
 * [scope] (a background thread), and until then the app follows the phone. Create it in Application.onCreate, so the
 * value is there before the first screen is drawn.
 */
class PrefsLookStore(context: Context, private val scope: CoroutineScope) : LookStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(ThemeMode.Auto)
    override val mode: StateFlow<ThemeMode> = state

    init {
        scope.launch { state.value = parse(prefs.getString(THEME, null)) }
    }

    override fun setMode(mode: ThemeMode) {
        state.value = mode
        scope.launch { prefs.edit().putString(THEME, mode.name.lowercase()).apply() }
    }

    companion object {
        const val FILE = "tick_look"
        const val THEME = "theme"

        /** The mode behind a stored word; [ThemeMode.Auto] for nothing or a word this version does not know. */
        fun parse(stored: String?): ThemeMode = ThemeMode.entries.firstOrNull { it.name.equals(stored, ignoreCase = true) } ?: ThemeMode.Auto
    }
}

/** The app's [LookStore]; the shell provides it. Outside a shell it is a store in memory. */
val LocalLookStore = staticCompositionLocalOf<LookStore> { MemoryLookStore() }

/** False where movement would be wrong: a screenshot test draws sheets and marks in their final place at once. */
val LocalMotion = staticCompositionLocalOf { true }
