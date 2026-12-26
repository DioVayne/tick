package nl.detussenpartij.tick.core.design

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * How the app looks, as the user set it on this phone (Settings → Display): what the web app keeps per device
 * (`data-theme`, `data-palette`, `data-font`, `data-density` and the language).
 *
 * @property palette the id of a [TickPalette]; a name this version does not know draws as the standard one.
 * @property language the language of the app, or [AppLanguage.Auto]: the phone's.
 * @property counter the number at Today in the bottom bar is there (`tick.badgeOff` in public/badge.js).
 */
data class Look(
    val mode: ThemeMode = ThemeMode.Auto,
    val palette: String = TickPalettes.Standard.id,
    val textSize: TextSize = TextSize.M,
    val density: RowDensity = RowDensity.Normal,
    val language: AppLanguage = AppLanguage.Auto,
    val counter: Boolean = true,
)

/** The language of the app: the phone's, or one of the two the app has texts in. */
enum class AppLanguage(val tag: String?) {
    Auto(null),
    English("en"),
    Dutch("nl");

    companion object {
        /** The choice behind a language tag (`nl`, `nl-NL`); [Auto] for nothing or a language the app has no texts in. */
        fun of(tag: String?): AppLanguage {
            val language = tag?.trim()?.substringBefore('-')?.substringBefore('_')?.lowercase()
            return entries.firstOrNull { it.tag != null && it.tag == language } ?: Auto
        }
    }
}

/**
 * The look the user chose, kept on this phone. Changing a value redraws the app at once.
 *
 * [loaded] is false until the stored look has been read: the first screen waits for it (a few milliseconds), so the
 * app never draws a frame in the wrong colours first.
 */
interface LookStore {
    val look: StateFlow<Look>
    val loaded: StateFlow<Boolean>

    /** The theme alone (the same value as `look.mode`). */
    val mode: StateFlow<ThemeMode>

    /** Changes the look: `change { it.copy(textSize = TextSize.L) }`. */
    fun change(change: (Look) -> Look)

    fun setMode(mode: ThemeMode) = change { it.copy(mode = mode) }

    /**
     * Asks the phone again which language the app has: from Android 13 on it can be changed in the phone's own
     * settings while the app is in the background.
     */
    fun refreshLanguage() {}
}

/**
 * What the phone itself must know about the look, outside the app's own drawing: the night mode (so the window the
 * system shows before the first frame has the right colours) and the language of the app. See [AndroidLookHost].
 */
interface LookHost {
    /** The language that counts now, given what the store kept ([stored]): Android 13 and later keep it themselves. */
    fun language(stored: AppLanguage): AppLanguage = stored

    /** The user chose [language]. */
    fun setLanguage(language: AppLanguage) {}

    /** The user chose [mode]; [told] is the mode the phone was told last (null: never). Returns what it knows now. */
    fun setNight(mode: ThemeMode, told: ThemeMode?): ThemeMode? = told

    /** No phone to tell: tests, screenshots. */
    object None : LookHost
}

/** A [LookStore] in memory: for tests and screenshots. */
class MemoryLookStore(look: Look = Look()) : LookStore {
    constructor(mode: ThemeMode) : this(Look(mode = mode))

    private val state = MutableStateFlow(look)
    private val modeState = MutableStateFlow(look.mode)
    override val look: StateFlow<Look> = state
    override val loaded: StateFlow<Boolean> = MutableStateFlow(true)
    override val mode: StateFlow<ThemeMode> = modeState
    override fun change(change: (Look) -> Look) {
        state.update(change)
        modeState.value = state.value.mode
    }
}

/**
 * [LookStore] in the SharedPreferences file [FILE]. Creating it does not wait for the disk: the file is read on
 * [scope] (a background thread). Create it first thing in `Application.onCreate`: the read is then done before the
 * first screen exists, and that screen holds its first frame until [loaded] in the rare start where it is not.
 *
 * The language is in the file only before Android 13; from 13 on the phone keeps it (see [AndroidLookHost]), so the
 * phone's own "App language" setting and the app's always say the same.
 */
class PrefsLookStore(context: Context, private val scope: CoroutineScope, private val host: LookHost = LookHost.None) : LookStore {
    private val app = context.applicationContext ?: context

    // Opened on [scope] too: nothing here touches the disk on the thread that made the store.
    private val prefs by lazy { app.getSharedPreferences(FILE, Context.MODE_PRIVATE) }
    private val state = MutableStateFlow(Look())
    private val modeState = MutableStateFlow(ThemeMode.Auto)
    private val loadedState = MutableStateFlow(false)
    private val changed = AtomicBoolean()
    override val look: StateFlow<Look> = state
    override val loaded: StateFlow<Boolean> = loadedState
    override val mode: StateFlow<ThemeMode> = modeState

    init {
        scope.launch {
            try {
                val stored = parse(prefs.getString(THEME, null), prefs.getString(PALETTE, null), prefs.getString(FONT, null), prefs.getString(DENSITY, null), prefs.getString(LANGUAGE, null))
                val read = stored.copy(language = host.language(stored.language), counter = !prefs.getBoolean(COUNTER_OFF, false))
                // A change made before the file was read (it cannot be by hand: the screen waits) is the newer one.
                if (!changed.get()) {
                    state.value = read
                    modeState.value = read.mode
                }
                // A theme chosen in a version that did not tell the phone yet: tell it once.
                val told = prefs.getString(NIGHT_TOLD, null)?.let(::parseMode)
                val now = host.setNight(state.value.mode, told)
                if (now != told) prefs.edit().putString(NIGHT_TOLD, now?.name?.lowercase()).apply()
            } catch (_: RuntimeException) {
                // An unreadable file: the look of a new install.
            } finally {
                loadedState.value = true
            }
        }
    }

    override fun change(change: (Look) -> Look) {
        changed.set(true)
        val before = state.value
        val after = change(before)
        if (after == before) return
        state.value = after
        modeState.value = after.mode
        if (after.language != before.language) host.setLanguage(after.language)
        val told = if (after.mode != before.mode) host.setNight(after.mode, null) else null
        scope.launch {
            val edit = prefs.edit()
                .putString(THEME, after.mode.name.lowercase())
                .putString(PALETTE, after.palette)
                .putString(FONT, after.textSize.name.lowercase())
                .putString(DENSITY, after.density.name.lowercase())
                .putString(LANGUAGE, after.language.tag)
                .putBoolean(COUNTER_OFF, !after.counter)
            if (told != null) edit.putString(NIGHT_TOLD, told.name.lowercase())
            edit.apply()
        }
    }

    override fun refreshLanguage() {
        if (!loadedState.value) return
        scope.launch {
            val now = host.language(state.value.language)
            state.update { if (it.language == now) it else it.copy(language = now) }
        }
    }

    companion object {
        const val FILE = "tick_look"
        const val THEME = "theme"
        const val PALETTE = "palette"
        const val FONT = "font"
        const val DENSITY = "density"
        const val LANGUAGE = "lang"

        /** Kept as what it is not, as the web app does (`tick.badgeOff`): without it the number is there. */
        const val COUNTER_OFF = "badge_off"

        /** The theme the phone was told last (`UiModeManager.setApplicationNightMode`). */
        const val NIGHT_TOLD = "night_told"

        /** The mode behind a stored word; [ThemeMode.Auto] for nothing or a word this version does not know. */
        fun parse(stored: String?): ThemeMode = parseMode(stored) ?: ThemeMode.Auto

        private fun parseMode(stored: String?): ThemeMode? = ThemeMode.entries.firstOrNull { it.name.equals(stored, ignoreCase = true) }

        /** The look behind the stored words; every word that is missing or unknown gives the value of a new install. */
        fun parse(theme: String?, palette: String?, font: String?, density: String?, language: String?): Look = Look(
            mode = parse(theme),
            palette = TickPalettes.byId(palette).id,
            textSize = TextSize.entries.firstOrNull { it.name.equals(font, ignoreCase = true) } ?: TextSize.M,
            density = RowDensity.entries.firstOrNull { it.name.equals(density, ignoreCase = true) } ?: RowDensity.Normal,
            language = AppLanguage.of(language),
        )
    }
}

/** The app's [LookStore]; the shell provides it. Outside a shell it is a store in memory. */
val LocalLookStore = staticCompositionLocalOf<LookStore> { MemoryLookStore() }

/** False where movement would be wrong: a screenshot test draws sheets and marks in their final place at once. */
val LocalMotion = staticCompositionLocalOf { true }
