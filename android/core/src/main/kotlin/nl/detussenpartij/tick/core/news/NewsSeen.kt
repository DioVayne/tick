package nl.detussenpartij.tick.core.news

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * What this phone has seen of "What's new": the day (`YYYY-MM-DD`) of the newest version that was open here, in the
 * SharedPreferences file [FILE]. The dot at Settings works from it. Read on [scope] (a background thread); until then
 * [loaded] is false and nothing shows a dot.
 */
class NewsSeenStore(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext ?: context

    // Opened on [scope] too: nothing here touches the disk on the thread that made the store.
    private val prefs by lazy { app.getSharedPreferences(FILE, Context.MODE_PRIVATE) }
    private val state = MutableStateFlow<String?>(null)
    private val loadedState = MutableStateFlow(false)

    /** The newest version seen on this phone, or null: none yet. */
    val seen: StateFlow<String?> = state
    val loaded: StateFlow<Boolean> = loadedState

    init {
        scope.launch {
            val stored = try {
                prefs.getString(KEY, null)
            } catch (_: RuntimeException) {
                null
            }
            state.value = News.newest(state.value, stored)
            loadedState.value = true
        }
    }

    /** The news up to [date] was open on this phone. Also told to the account, when something keeps it ([NewsSeenSync]). */
    fun mark(date: String) {
        val now = News.newest(state.value, date) ?: return
        if (now == state.value) return
        state.value = now
        scope.launch { prefs.edit().putString(KEY, now).apply() }
        NewsSeenSync.account?.mark(now)
    }

    companion object {
        const val FILE = "tick_news"
        const val KEY = "seen"
    }
}

/**
 * The hook for keeping "seen" in step with the account, as the web app does (`newsSeen` in /config.js, written with
 * `PATCH /api/settings`): then the dot is gone on every device once the news was read on one.
 *
 * `TickCore` sets [account] once, at the start of the app (`core.settings.AccountNews`); "What's new" then takes the
 * newer of the phone's and the account's day ([News.newest]) and tells the account what was seen here. Without it
 * (a test, a preview) the app works from what this phone has seen.
 */
interface NewsSeenSync {
    /** The day the account has seen the news up to, or null while that is not known. */
    val seen: Flow<String?>

    /** This phone has now seen the news up to [date]; send it to the account (never an older day than it has). */
    fun mark(date: String)

    companion object {
        /** The one place to connect "seen" with the account; null: this phone only. */
        @Volatile var account: NewsSeenSync? = null
    }
}
