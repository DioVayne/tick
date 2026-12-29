package nl.detussenpartij.tick.core.feature

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Every feature of the app, and which of them are on.
 *
 * The app makes one registry at start, with its list of features (one line per feature). A feature is **enabled**
 * when all three layers agree:
 *
 * 1. **Build**: its id is not in [BuildFlags.compiledOut], and its own [Feature.available] accepts the build
 *    (the Play build leaves some things out).
 * 2. **Server**: its own [Feature.available] accepts the server's answer ([ServerConfig], from `GET /api/config`).
 * 3. **User**: the user did not switch it off ([UserSwitches]); features with [Feature.userSwitchable] false skip
 *    this layer.
 *
 * Everything that draws or starts work asks [enabled] (or collects [enabledFlow] to follow changes): a feature that
 * is off contributes nothing. After [startBackground] the registry also calls [Feature.start] and [Feature.stop]
 * as features go on and off.
 */
class FeatureRegistry(
    features: List<Feature>,
    private val build: BuildFlags,
    private val user: UserSwitches,
    server: ServerConfig = ServerConfig.NONE,
) {
    /** All features of this app, in the order they were listed. */
    val all: List<Feature> = features.toList()

    private val lock = Any()
    private var ctx = FeatureContext(build, server, user)
    private var background = false

    // Asked for before the user's switches were read ([startBackground]).
    private var asked = false
    private var running = emptyList<Feature>()

    // Worked out on first use, not when the registry is made: it reads the user's switches ([load]).
    private val state by lazy { MutableStateFlow(compute()) }
    private val loadedState = MutableStateFlow(user.ready)
    private val serverState = MutableStateFlow(server)

    init {
        for (f in all) require(ID.matches(f.id)) { "feature id '${f.id}' must be lowercase letters and digits, starting with a letter" }
        val twice = all.groupBy { it.id }.filterValues { it.size > 1 }.keys
        require(twice.isEmpty()) { "feature ids listed twice: $twice" }
        user.onChange { refresh() }
    }

    /**
     * Is it known which features are on? Until then the app draws no screen: [enabled] and [enabledFlow] do answer,
     * but the first to ask waits for the disk. For code that runs without a screen that is right.
     */
    val loaded: StateFlow<Boolean> = loadedState.asStateFlow()

    /** Reads the user's switches. Call it at the start of the app, on a background thread. */
    fun load() {
        enabled()
        loadedState.value = true
        synchronized(lock) { if (asked) startBackground() }
    }

    /** The three layers as they are now. */
    val context: FeatureContext get() = synchronized(lock) { ctx }

    /** The features that are on, in list order. */
    fun enabled(): List<Feature> = state.value

    /** [enabled], as a flow that gives a new list when a switch on any layer changes. */
    val enabledFlow: StateFlow<List<Feature>> get() = state

    /** What the server said last ([FeatureContext.server]), as a flow: some of its answers change no feature, but do change what a feature shows. */
    val serverFlow: StateFlow<ServerConfig> = serverState.asStateFlow()

    fun isEnabled(featureId: String): Boolean = enabled().any { it.id == featureId }

    /**
     * The features the user can switch on and off now (Settings → Features): present in this build, allowed by the
     * server, and [Feature.userSwitchable].
     */
    fun switchable(): List<Feature> = synchronized(lock) { all.filter { it.userSwitchable && exists(it) } }

    /** The features the user switched off here ([switchable] without [enabled]). */
    fun switchedOff(): List<Feature> = enabled().toSet().let { on -> switchable().filter { it !in on } }

    /** The server answered (or the stored answer was read): layer 2 changes. */
    fun setServerConfig(server: ServerConfig) {
        synchronized(lock) {
            if (server == ctx.server) return
            ctx = FeatureContext(build, server, user)
        }
        refresh()
        serverState.value = server
    }

    /**
     * Start the background work of the enabled features, and from now on start and stop a feature's work when it
     * goes on or off. Call it when the first screen is on its way; calling again does nothing.
     *
     * A feature the user switched off gets one [Feature.stop] here: what an earlier start of the app left behind (an
     * alarm, places the phone watches, a share target) must go too, also when the switch was turned off at a moment
     * that nobody heard it. Only the user's switch counts for this: what the server says may not be known yet, and
     * what is not in this build has nothing to stop.
     *
     * The screen asks on the main thread, a moment after its first frame, and a busy phone may not have read the user's
     * switches by then. Then nobody waits for the disk here: the work starts as soon as [load] is done, on its thread.
     */
    fun startBackground() = synchronized(lock) {
        if (background) return
        asked = !user.ready
        if (asked) return
        background = true
        all.filter { it.userSwitchable && it.id !in build.compiledOut && !user.isOn(it.id) }.forEach { it.stop() }
        refresh()
    }

    /** Offer [event] to the enabled features in list order; true when one of them handled it. */
    fun dispatch(event: NotificationEvent): Boolean = enabled().any { it.onNotification(event) }

    /** The language of the app changed: every enabled feature redoes what it made in the old one ([Feature.onLanguageChanged]). */
    fun languageChanged() {
        for (feature in enabled()) {
            try {
                feature.onLanguageChanged()
            } catch (_: RuntimeException) {
                // one feature that fails does not stop the others
            }
        }
    }

    /** The screens of the enabled features for [place], in order. */
    fun destinations(place: NavPlace): List<Destination> = destinations(enabled()).filter { it.place == place }

    /** The screen with this id, if its feature is on. */
    fun destination(id: String): Destination? = enabled().firstNotNullOfOrNull { f -> f.destinations().firstOrNull { it.id == id } }

    private fun exists(f: Feature) = f.id !in build.compiledOut && f.available(ctx)

    private fun compute(): List<Feature> = all.filter { exists(it) && (!it.userSwitchable || user.isOn(it.id)) }

    /**
     * Work out the enabled list again and bring the background work in step. Start and stop run under the lock, so
     * two changes at the same moment cannot start and stop one feature in the wrong order.
     */
    private fun refresh() = synchronized(lock) {
        val now = compute()
        state.value = now
        val wanted = if (background) now else emptyList()
        val stop = running - wanted.toSet()
        val start = wanted - running.toSet()
        running = wanted
        stop.forEach { it.stop() }
        start.forEach { it.start(ctx) }
    }

    companion object {
        private val ID = Regex("[a-z][a-z0-9]*")

        /** All screens of [features], low [Destination.order] first (ties keep list order). */
        fun destinations(features: List<Feature>): List<Destination> = features.flatMap { it.destinations() }.sortedBy { it.order }
    }
}
