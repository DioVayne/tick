package nl.detussenpartij.tick.ui

import android.app.Application
import android.os.Process
import android.os.StrictMode
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.perf.StartTimer

/**
 * The process: holds what lives as long as the app does: the feature registry and the data layer.
 *
 * Nothing here may wait for the disk or the network: this runs before the first frame of every start.
 */
class TickApp : Application() {
    /** Every feature of the app and which are on; see [FeatureList]. */
    lateinit var features: FeatureRegistry
        private set

    /** The data layer; screens use `data.repository` (tasks, lists, the login, the state of the sync). */
    val data: TickCore get() = TickCore.get(this)

    override fun onCreate() {
        super.onCreate()
        StartTimer.processStarted(Process.getStartElapsedRealtime())
        if (BuildConfig.DEBUG) {
            // Debug builds say so in the log when something reads the disk or the network on the main thread.
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build())
        }
        features = FeatureRegistry(
            features = FeatureList.all,
            build = FeatureList.buildFlags(playStore = BuildConfig.PLAY_STORE),
            user = PrefsUserSwitches(this),
        )
        // The data layer: making it reads nothing; it reads the login and syncs on its own background thread, and
        // from there tells the registry what the server allows (layer 2 of the feature switches).
        TickCore.setup = TickCore.Setup(defaultBase = BuildConfig.TICK_BASE)
        val core = TickCore.get(this)
        core.start()
        core.scope.launch { core.repository.serverConfig.collect(features::setServerConfig) }
    }
}
