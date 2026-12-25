package nl.detussenpartij.tick.screenshots

import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import nl.detussenpartij.tick.CouldNotShow
import nl.detussenpartij.tick.core.crash.CrashAbout
import nl.detussenpartij.tick.core.crash.CrashLog
import nl.detussenpartij.tick.core.crash.CrashRecorder
import nl.detussenpartij.tick.core.crash.LocalCrashLog
import nl.detussenpartij.tick.ui.AppRoot
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * What the app shows after it stopped by itself (the bar of `CrashViews.kt` over the whole app) and in place of a
 * screen that could not be worked out, drawn as [ScreenshotTest] draws the other screens. Run with
 * `./gradlew :tick:testDebugUnitTest -Pscreenshots`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class CrashScreenshotTest {
    private val shots = ScreenshotTest()

    /** A [CrashLog] with a report of a stop on the Calendar, as the start after it finds it. */
    private fun stopped(): CrashLog {
        val dir = File(RuntimeEnvironment.getApplication().cacheDir, "crash-shots").apply { deleteRecursively() }
        val about = CrashAbout("2.0.0", 2000, "16", 36, "Google Pixel 9")
        CrashRecorder({ dir }, about).apply {
            screen = "calendar"
            record(Thread.currentThread(), IllegalStateException())
        }
        return CrashLog(CrashRecorder({ dir }, about), CoroutineScope(Dispatchers.Unconfined))
    }

    @Test fun `the start after the app stopped by itself - the bar over the app`() = shots.everyLook { lang, night ->
        val tick = SampleTick(lang)
        val crashes = stopped()
        shots.shot("crash-bar", lang, night, tick) { AppRoot(tick.features, tick.repo, tick.actions, tick.look, crashes = crashes) }
    }

    @Test fun `the bar over the login, and with large text`() {
        for (lang in listOf("nl", "en")) {
            val out = SampleTick(lang, loggedIn = false)
            val crashes = stopped()
            shots.shot("crash-bar-login", lang, false, out) { AppRoot(out.features, out.repo, out.actions, out.look, crashes = crashes) }
            val tick = SampleTick(lang)
            val again = stopped()
            shots.shot("crash-bar-large", lang, false, tick, fontScale = 1.5f) { AppRoot(tick.features, tick.repo, tick.actions, tick.look, crashes = again) }
        }
    }

    @Test fun `a screen that could not be worked out`() = shots.everyLook { lang, night ->
        val tick = SampleTick(lang)
        val crashes = stopped()
        shots.shot("could-not-show", lang, night, tick) {
            CompositionLocalProvider(LocalCrashLog provides crashes) { CouldNotShow(IllegalStateException()) {} }
        }
    }
}
