package nl.detussenpartij.tick.ui

import android.app.Application
import android.os.Process
import android.os.StrictMode
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.perf.StartTimer

/**
 * The process: holds what lives as long as the app does. For now that is the feature registry.
 *
 * Nothing here may wait for the disk or the network: this runs before the first frame of every start.
 */
class TickApp : Application() {
    /** Every feature of the app and which are on; see [FeatureList]. */
    lateinit var features: FeatureRegistry
        private set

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
    }
}
