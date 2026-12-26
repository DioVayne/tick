package nl.detussenpartij.tick.core.feature

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Layer 1 of the feature switches: what this build of the app contains. Fixed when the app is built.
 *
 * @property playStore the Google Play build (`-PtickPreset=play`); it leaves out what Play does not allow.
 * @property compiledOut ids of features this build does not have at all.
 */
data class BuildFlags(
    val playStore: Boolean = false,
    val compiledOut: Set<String> = emptySet(),
)

/**
 * Layer 2: what the Tick server this app talks to allows, from `GET /api/config`, honoured exactly as the PWA does.
 * Until the first answer (and when it was never stored) this is [ServerConfig.NONE]: nothing extra is on.
 *
 * @property testFeatures names in `testFeatures`: features that only exist on Ticks that list them (`TEST_FEATURES`).
 * @property flags the other yes/no answers by their JSON name, e.g. `voiceTasks`, `calendarFeeds`.
 */
data class ServerConfig(
    val testFeatures: Set<String> = emptySet(),
    val flags: Map<String, Boolean> = emptyMap(),
) {
    fun testFeature(name: String): Boolean = name in testFeatures
    fun flag(name: String): Boolean = flags[name] == true

    companion object {
        val NONE = ServerConfig()
    }
}

/**
 * Layer 3: the user's own switches (Settings → Features), kept on the phone. A feature is on until the user turns it
 * off.
 */
interface UserSwitches {
    /** The switches are in memory: [isOn] answers without waiting for the disk. */
    val ready: Boolean get() = true

    fun isOn(featureId: String): Boolean
    fun set(featureId: String, on: Boolean)

    /** Calls [listener] with the feature id after every change, until the returned handle is closed. */
    fun onChange(listener: (featureId: String) -> Unit): AutoCloseable
}

/** [UserSwitches] that live in memory: for tests, screenshots and previews. */
class MemoryUserSwitches(off: Set<String> = emptySet()) : UserSwitches {
    private val off: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply { addAll(off) }
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

    override fun isOn(featureId: String): Boolean = featureId !in off

    override fun set(featureId: String, on: Boolean) {
        val changed = if (on) off.remove(featureId) else off.add(featureId)
        if (changed) listeners.forEach { it(featureId) }
    }

    override fun onChange(listener: (String) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }
}

/**
 * The three switch layers together, as a feature sees them in [Feature.available]. [build] and [server] are a
 * snapshot; the registry makes a new context when the server's answer changes.
 */
class FeatureContext(
    val build: BuildFlags,
    val server: ServerConfig,
    val user: UserSwitches,
)
