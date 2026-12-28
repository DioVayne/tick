package nl.detussenpartij.tick.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.compositionContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.PhoneChecks
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.PrefsAccountStore
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.drive.DriveFix
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.UserSwitches
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.core.web.WebHost
import nl.detussenpartij.tick.feature.celebrate.CelebrateFeature
import nl.detussenpartij.tick.feature.drive.DriveState
import nl.detussenpartij.tick.feature.news.NewsState
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.SettingsTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The main thread draws; the phone's storage is for the others. From the start of the process until a screen is there
 * nothing on the main thread opens or reads a file with preferences. On a phone StrictMode reports such a reading only
 * when it comes before Android has the file ready, so now and then; [WatchedPrefs] reports each one that no other thread
 * went before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TickApp::class, shadows = [WatchedPrefs::class])
class StartDiskTest {
    private val app: TickApp get() = RuntimeEnvironment.getApplication() as TickApp

    /** [screen]: is about to draw every time. Nothing really draws here, and the app counts from its first frame. */
    private fun until(what: String, frames: BroadcastFrameClock? = null, screen: Activity? = null, done: () -> Boolean) {
        for (i in 1..400) {
            if (done()) return
            Thread.sleep(10)
            Snapshot.sendApplyNotifications()
            frames?.sendFrame(i * 16_000_000L)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            screen?.window?.decorView?.viewTreeObserver?.dispatchOnPreDraw()
        }
        throw AssertionError("not in time: $what")
    }

    @After fun tearDown() {
        WatchedPrefs.onMain.clear()
        OpenRequests.request.value?.let { OpenRequests.done(it) }
        ReflectionHelpers.setStaticField(TickCore::class.java, "instance", null)
    }

    @Test fun `making the app reads nothing on the main thread`() {
        // The app of this test was made before it began, with nothing in memory.
        assertEquals(emptyList<String>(), WatchedPrefs.onMain.distinct())
    }

    /**
     * As in a new process. Android keeps every file that was read once, and Robolectric made the app before this test
     * began: then the files the app reads at its start are there already, and nobody is seen waiting for them.
     */
    private fun nothingInMemory() {
        val files = Class.forName("android.app.ContextImpl")
        synchronized(files) { ReflectionHelpers.getStaticField<MutableMap<*, *>?>(files, "sSharedPrefsCache")?.clear() }
    }

    /** Did the features start what they do behind the screens? That begins a moment after the first frame. */
    private fun working(): Boolean = ReflectionHelpers.getField(app.features, "background")

    /** [slow]: nothing can be read for longer than the app waits for anything; every thread for that is busy. */
    private fun opened(screen: String, slow: Boolean = false, then: () -> Unit = {}) {
        app.getSharedPreferences(PrefsAccountStore.FILE, Context.MODE_PRIVATE).edit()
            .putString(PrefsAccountStore.BASE, "http://127.0.0.1:9").putString(PrefsAccountStore.TOKEN, "tick_test").putString(PrefsAccountStore.USER_ID, "sam").commit()
        ReflectionHelpers.setStaticField(TickCore::class.java, "instance", null)
        nothingInMemory()
        // Read on a thread of its own, as in the app (another test may have changed that).
        NewsState.reader = Dispatchers.IO
        NewsState.forget()
        val free = CountDownLatch(1)
        if (slow) {
            val threads = maxOf(64, Runtime.getRuntime().availableProcessors()) // as many as Dispatchers.IO has
            val busy = CountDownLatch(threads)
            repeat(threads) { CoroutineScope(Dispatchers.IO).launch { busy.countDown(); free.await() } }
            assertTrue("every thread is busy", busy.await(10, TimeUnit.SECONDS))
        }
        WatchedPrefs.onMain.clear()
        app.onCreate()
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Handler(Looper.getMainLooper()).asCoroutineDispatcher() + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        val controller = Robolectric.buildActivity(NextActivity::class.java, Intent().putExtra(Notices.EXTRA_SCREEN, screen))
        try {
            controller.get().window.decorView.compositionContext = recomposer
            controller.setup()
            if (slow) {
                var frames = 0
                until("longer than the app waits for anything", clock, controller.get()) { frames++ > 150 }
                assertEquals(emptyList<String>(), WatchedPrefs.onMain.distinct())
                assertFalse("the work behind the screens waits for the switches", working())
                free.countDown()
            }
            until("logged in", clock, controller.get()) { app.data.repository.account.value is AccountState.LoggedIn }
            until("$screen is open", clock, controller.get()) { OpenRequests.request.value == null }
            until("the work behind the screens has begun", clock, controller.get(), ::working)
            var more = 0
            until("the screen had its time", clock, controller.get()) { more++ > 60 }
            then()
            assertEquals(emptyList<String>(), WatchedPrefs.onMain.distinct())
        } finally {
            free.countDown()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            scope.cancel()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test fun `starting on the tasks`() = opened(Dest.TASKS)

    @Test fun `starting on Settings`() = opened(Dest.SETTINGS)

    /** The first page of the Tick inside the app: that something of the account may be in it is noted before it is made. */
    @Test fun `opening a page of the Tick`() = opened(Dest.TASKS) {
        WebHost.opened(app)
        WebHost.closed()
    }

    /** A drive that begins: the first location comes at once, from what the phone knew already. */
    @Test fun `the first location of the driving mode`() {
        val locations = DriveState.locations
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        DriveState.reset()
        nothingInMemory()
        WatchedPrefs.onMain.clear()
        var came = 0
        DriveState.locations = { _, onFix ->
            onFix(DriveFix(52.0907, 5.1214, 12.0, 0.0, 1))
            came++
            AutoCloseable {}
        }
        try {
            val sample = SettingsTick("en")
            appStage(sample.tick, content = { CompositionLocalProvider(LocalWorkDispatcher provides Dispatchers.IO) { Shell(sample.tick.features, BackStack(Screen.Destination(Dest.TASKS))) } }) {
                until("a location") { came > 0 }
            }
        } finally {
            DriveState.locations = locations
            DriveState.reset()
        }
        assertEquals(emptyList<String>(), WatchedPrefs.onMain.filter { "tick-drive" in it })
    }

    /**
     * A screen has its own way to the files, and Android looks at the folder again for each of those. The app's own way
     * was used long before.
     */
    @Test fun `what Settings asks of the phone goes by the application, not by the screen`() {
        val screen = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) = error("$name by the screen")
        }
        assertFalse(PhoneChecks.read(screen).roadOn)
    }

    /** The folder of the pictures of the party: Android makes it on the disk when it is asked for. */
    @Test fun `the layer of the party asks for no folder while it is drawn`() {
        val onMain = CopyOnWriteArrayList<String>()
        val watched = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getCacheDir(): File {
                if (Looper.myLooper() == Looper.getMainLooper()) onMain += Throwable().stackTrace.take(4).joinToString(" < ")
                return super.getCacheDir()
            }
        }
        val tick = SampleTick("en")
        appStage(tick, content = { CompositionLocalProvider(LocalContext provides watched, LocalMotion provides true) { CelebrateFeature.appLayer { null } } }) { settle() }
        assertEquals(emptyList<String>(), onMain)
    }

    /** The work behind the screens starts a moment after the first frame. It must not read the switches itself then. */
    @Test fun `starting while nothing can be read yet`() = opened(Dest.TASKS, slow = true)

    /** The page of [feature] comes on the screen and says [text]; what it keeps itself is not read by the main thread. */
    private fun page(feature: String, file: String, text: Int) {
        val tick = SampleTick("en")
        appStage(tick, content = { CompositionLocalProvider(LocalWorkDispatcher provides Dispatchers.IO) { Shell(tick.features, BackStack(Screen.Destination(feature))) } }) {
            until("$feature is there") { has(app.getString(text)) }
        }
        assertEquals(emptyList<String>(), WatchedPrefs.onMain.filter { file in it })
    }

    @Test fun `the Calendar`() = page("calendar", "tick.calendar", R.string.cal_agenda)

    @Test fun `Tidy up`() = page("manager", "tick.manager", R.string.mgr_lists)

    @Test fun `no screen before it is known which features are on, and then at once the right ones`() {
        val switches = object : UserSwitches by MemoryUserSwitches(off = setOf("today", "calendar")) {
            override val ready = false
        }
        val tick = SampleTick("en")
        val features = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), switches)
        appStage(tick, features = features, content = { AppRoot(features, tick.repo, tick.actions, tick.look) }) {
            assertEquals(emptyList<String>(), all())
            features.load()
            settle()
            assertTrue("the tasks, the start screen is off: ${all()}", has("Weekly shopping"))
            assertFalse(has(app.getString(R.string.bb_calendar)))
        }
    }
}

/** Android's file of preferences, that tells who opens or reads it on the main thread. */
@Implements(className = "android.app.SharedPreferencesImpl", isInAndroidSdk = false)
class WatchedPrefs {
    @RealObject private lateinit var real: Any

    /** Another thread had it already: then it is in memory, and nobody waits. */
    @Volatile private var inMemory = false

    @Implementation
    @Suppress("unused")
    protected fun startLoadFromDisk() {
        note("opens")
        ReflectionHelpers.callInstanceMethod<Any?>(real, Shadow.directMethodName(IMPL, "startLoadFromDisk"))
    }

    @Implementation
    @Suppress("unused")
    protected fun awaitLoadedLocked() {
        if (!inMemory) note("reads")
        ReflectionHelpers.callInstanceMethod<Any?>(real, Shadow.directMethodName(IMPL, "awaitLoadedLocked"))
        if (Looper.myLooper() != Looper.getMainLooper()) inMemory = true
    }

    private fun note(what: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        val by = Throwable().stackTrace.filter { it.className.startsWith("nl.detussenpartij") && "WatchedPrefs" !in it.className }
        // What the test itself does with preferences is not the app's.
        if (by.isEmpty() || by.first().className.contains("Test")) return
        val file = ReflectionHelpers.getField<java.io.File>(real, "mFile").name
        onMain += "$what $file: " + by.take(3).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber }
    }

    companion object {
        private const val IMPL = "android.app.SharedPreferencesImpl"

        /** Every time the main thread opened or read a file, and where in the app. */
        val onMain = CopyOnWriteArrayList<String>()
    }
}
