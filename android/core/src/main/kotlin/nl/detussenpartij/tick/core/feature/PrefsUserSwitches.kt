package nl.detussenpartij.tick.core.feature

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The user's feature switches in the SharedPreferences file [FILE]: one boolean per feature id, absent means on.
 *
 * Creating this does not wait for the disk: Android loads the file in the background and only the first [isOn] waits
 * for that to finish. Create it in Application.onCreate so the file is there before the first screen asks.
 */
class PrefsUserSwitches(context: Context) : UserSwitches {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

    // SharedPreferences only keeps a weak reference to its listeners: this field keeps ours alive.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null) listeners.forEach { it(key) }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun isOn(featureId: String): Boolean = prefs.getBoolean(featureId, true)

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
