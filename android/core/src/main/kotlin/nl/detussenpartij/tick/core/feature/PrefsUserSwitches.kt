package nl.detussenpartij.tick.core.feature

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The user's feature switches in the SharedPreferences file [FILE]: one boolean per feature id, absent means on.
 *
 * Creating this does not touch the disk; the first [isOn] opens the file and waits for it. At the start of the app
 * that is `FeatureRegistry.load`, on a background thread.
 */
class PrefsUserSwitches(context: Context) : UserSwitches {
    private val app = context.applicationContext
    private val prefs: SharedPreferences by lazy {
        app.getSharedPreferences(FILE, Context.MODE_PRIVATE).also { it.registerOnSharedPreferenceChangeListener(prefsListener) }
    }
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

    // SharedPreferences only keeps a weak reference to its listeners: this field keeps ours alive.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null) listeners.forEach { it(key) }
    }

    @Volatile override var ready: Boolean = false
        private set

    override fun isOn(featureId: String): Boolean = prefs.getBoolean(featureId, true).also { ready = true }

    override fun set(featureId: String, on: Boolean) {
        prefs.edit().apply { if (on) remove(featureId) else putBoolean(featureId, false) }.apply()
    }

    override fun onChange(listener: (String) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    companion object {
        const val FILE = "tick_features_user"
    }
}
