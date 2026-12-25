package nl.detussenpartij.tick.ui

import android.app.Application
import android.content.res.Configuration
import android.os.Process
import android.os.StrictMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.AndroidLookHost
import nl.detussenpartij.tick.core.design.AppLocale
import nl.detussenpartij.tick.core.design.LookStore
import nl.detussenpartij.tick.core.design.PrefsLookStore
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.perf.StartTimer
import nl.detussenpartij.tick.core.tasklist.ListActions
import nl.detussenpartij.tick.core.tasklist.TaskActions

/**
 * The process: holds what lives as long as the app does: the feature registry, the data layer, how the app looks and
 * what was ticked a moment ago.
 *
 * Nothing here may wait for the disk or the network: this runs before the first frame of every start.
 */
class TickApp : Application() {
    /** Every feature of the app and which are on; see [FeatureList]. */
    lateinit var features: FeatureRegistry
        private set

    /** The look the user chose on this phone: the theme, the colours, the text size, the spacing and the language. */
    lateinit var look: LookStore
        private set

    /** The data layer; screens use `data.repository` (tasks, lists, the login, the state of the sync). */
    val data: TickCore get() = TickCore.get(this)

    /** Ticking and Undo, for every screen; here so a rotation does not lose the last ticks. */
    val actions: TaskActions by lazy { TaskActions(data.repository, data.scope) }

    /** Deleting and moving with Undo, pinning and dragging to another place, for every screen. */
    val listActions: ListActions by lazy { ListActions(data.repository, data.scope) }

    override fun onCreate() {
        super.onCreate()
        StartTimer.processStarted(Process.getStartElapsedRealtime())
        if (BuildConfig.DEBUG) {
            // Debug builds say so in the log when something reads the disk or the network on the main thread.
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build())
        }
        // The data layer: making it reads nothing; it reads the login and syncs on its own background thread, and
        // from there tells the registry what the server allows (layer 2 of the feature switches). A ticked repeating
        // task moves on at once: TickCore's default is the repeat rules of :logic.
        TickCore.setup = TickCore.Setup(defaultBase = BuildConfig.TICK_BASE)
        val core = TickCore.get(this)
        // First of all the look, so it is read (on a background thread) while the rest of the app is made: the first
        // screen then has the colours, the text size and the language the user chose in its very first frame.
        look = PrefsLookStore(this, core.scope, AndroidLookHost(this))
        features = FeatureRegistry(
            features = FeatureList.all,
            build = FeatureList.buildFlags(playStore = BuildConfig.PLAY_STORE),
            user = PrefsUserSwitches(this),
        )
        core.start()
        core.scope.launch { core.repository.serverConfig.collect(features::setServerConfig) }
        // Before Android 13 the app changes its language itself: what shows texts outside a screen (the names of
        // the notification channels, the widget) hears it here. From 13 on the phone says so (LocaleChangedReceiver).
        if (!AppLocale.byPhone) {
            core.scope.launch {
                look.loaded.first { it }
                look.look.map { it.language }.distinctUntilChanged().drop(1).collect { features.languageChanged() }
            }
        }
    }

    /** The phone's settings changed (its language, among others): before Android 13 the app's own language is set again. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLocale.applyToApp(this)
    }
}
