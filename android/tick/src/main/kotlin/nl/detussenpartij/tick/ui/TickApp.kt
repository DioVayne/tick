package nl.detussenpartij.tick.ui

import android.app.Application
import android.content.res.Configuration
import android.os.Build
import android.os.Process
import android.os.StrictMode
import java.io.File
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.BatteryChoice
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.OldWindow
import nl.detussenpartij.tick.core.crash.CrashAbout
import nl.detussenpartij.tick.core.crash.CrashLog
import nl.detussenpartij.tick.core.crash.CrashRecorder
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.AndroidLookHost
import nl.detussenpartij.tick.core.design.AppLocale
import nl.detussenpartij.tick.core.design.LookStore
import nl.detussenpartij.tick.core.design.PrefsLookStore
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.perf.StartTimer
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.taskedit.ComposerDrafts
import nl.detussenpartij.tick.core.tasklist.ListActions
import nl.detussenpartij.tick.core.tasklist.TaskActions
import nl.detussenpartij.tick.core.tasklist.undoTime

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

    /** What was kept of the last time the app stopped by itself, and the screen that is open now. */
    lateinit var crashes: CrashLog
        private set

    /** The data layer; screens use `data.repository` (tasks, lists, the login, the state of the sync). */
    val data: TickCore get() = TickCore.get(this)

    /** Ticking and Undo, for every screen; here so a rotation does not lose the last ticks. */
    val actions: TaskActions by lazy { TaskActions(data.repository, data.scope, undoMs = undoTime(this)) }

    /** Deleting and moving with Undo, pinning and dragging to another place, for every screen. */
    val listActions: ListActions by lazy { ListActions(data.repository, data.scope, undoMs = undoTime(this)) }

    override fun onCreate() {
        // Before anything else: from here on an error nobody caught is written down before the app stops (see
        // CrashRecorder). Making the recorder reads and writes nothing, and it never sends anything anywhere.
        val recorder = CrashRecorder(
            dir = { File(applicationInfo.dataDir, CRASH_DIR) },
            about = CrashAbout(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, Build.VERSION.RELEASE.orEmpty(), Build.VERSION.SDK_INT, (Build.MANUFACTURER.orEmpty() + " " + Build.MODEL.orEmpty()).trim()),
        )
        recorder.install()
        super.onCreate()
        // From Android 13 on; a start without a screen (the widget, a notification) has the phone's language until then.
        AppLocale.applyToApp(this)
        StartTimer.processStarted(Process.getStartElapsedRealtime())
        if (BuildConfig.DEBUG) {
            // Debug builds say so in the log when something reads the disk or the network on the main thread.
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build())
        }
        // The data layer: making it reads nothing; it reads the login and syncs on its own background thread, and
        // from there tells the registry what the server allows (layer 2 of the feature switches). A ticked repeating
        // task moves on at once: TickCore's default is the repeat rules of :logic.
        TickCore.setup = TickCore.Setup(
            defaultBase = BuildConfig.TICK_BASE,
            // The app that comes in the place of the current one (docs/switch-over.md) is Tick itself, and takes over.
            deviceSuffix = if (BuildConfig.SWITCHED) "" else " (Tick Next)",
            takesOver = BuildConfig.SWITCHED,
            keeps = { FeatureList.keeps },
            afterCreates = { FeatureList.afterCreates },
        )
        val core = TickCore.get(this)
        // What was kept of the last stop is read on the data layer's background thread; the first screen waits for it.
        crashes = CrashLog(recorder, core.scope)
        // First of all the look, so it is read (on a background thread) while the rest of the app is made: the first
        // screen then has the colours, the text size and the language the user chose in its very first frame.
        look = PrefsLookStore(this, core.scope, AndroidLookHost(this))
        features = FeatureRegistry(
            features = FeatureList.all,
            build = FeatureList.buildFlags(playStore = BuildConfig.PLAY_STORE),
            user = PrefsUserSwitches(this),
        )
        // What the first screen needs of the phone besides the look: which features the user has on, and what was said
        // about the battery. No screen is drawn before it is there (AppRoot), and nothing waits for it here.
        core.scope.launch {
            BatteryChoice.load(this@TickApp)
            features.load()
        }
        SyncHooks.accountWiped += { context ->
            if (!mayReturn) {
                BigState.wipe(context)
                ComposerDrafts.clear()
            }
        }
        if (BuildConfig.SWITCHED) OldWindow.watch()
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

    private companion object {
        /**
         * Where the report of a stop is kept, under the app's own data folder: Android's folder for what never goes
         * into a backup (`noBackupFilesDir`), named here so that the start of the app does not touch the disk for it.
         */
        const val CRASH_DIR = "no_backup/crash"
    }

    /**
     * The phone's settings changed (its language, among others), or, from Android 13 on, the last screen closed and took
     * the language of the app with it: the application gets the app's own language again.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLocale.applyToApp(this)
    }
}
