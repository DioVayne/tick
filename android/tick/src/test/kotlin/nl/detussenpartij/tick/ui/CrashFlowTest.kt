package nl.detussenpartij.tick.ui

import android.content.ClipboardManager
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import nl.detussenpartij.tick.core.crash.CrashAbout
import nl.detussenpartij.tick.core.crash.CrashLog
import nl.detussenpartij.tick.core.crash.CrashRecorder
import nl.detussenpartij.tick.core.crash.LocalCrashLog
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.feature.calendar.CalendarScreen
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * What a person sees of the last time the app stopped by itself (the bar of `CrashViews.kt` in [AppRoot]), where the
 * app starts after two stops in a row with the same screen open, and what the Calendar shows when it cannot be
 * worked out. The recorder itself is tested in `:core` (`CrashRecorderTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CrashFlowTest {
    private val dir: File by lazy { File(RuntimeEnvironment.getApplication().cacheDir, "crash-flow-test") }
    private val about = CrashAbout("2.0.0-test", 1004, "16", 36, "Google Pixel 6")
    private val title = "Tick stopped unexpectedly last time."

    private fun recorder() = CrashRecorder({ dir }, about)
    private fun log(recorder: CrashRecorder) = CrashLog(recorder, CoroutineScope(Dispatchers.Unconfined))

    /** The app stopped with [screen] open, [times] starts in a row. The error quotes a task, as errors do. */
    private fun stopped(screen: String, times: Int = 1) = repeat(times) {
        recorder().apply {
            started()
            this.screen = screen
            record(Thread.currentThread(), IllegalStateException("Key \"Dentist with Sanne\" was already used"))
        }
    }

    private fun copied(): String =
        RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString().orEmpty()

    @After fun tidy() {
        dir.deleteRecursively()
    }

    @Test fun `the start after a stop says so, gives the details to copy, and is quiet again once dismissed`() {
        stopped("calendar")
        val recorder = recorder()
        val crashes = log(recorder)
        val tick = SampleTick("en")
        appStage(tick, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look, crashes = crashes) }) {
            assertTrue(all().toString(), has(title) && has("The details are only on this phone. Copy them to pass them on."))
            for (button in listOf("Copy details", "Dismiss")) assertTrue("$button: ${touchSize(button)}", touchSize(button) >= 48f)
            // The app itself is there under the bar: the start screen, as on any start.
            assertEquals(Dest.TASKS, recorder.screen)
            click("Copy details")
            val text = copied()
            assertTrue(text, text.startsWith("Tick 2.0.0-test (1004)\nAndroid 16 (API 36)\nPhone: Google Pixel 6\nScreen: calendar\n") && "java.lang.IllegalStateException" in text)
            assertFalse(text, "Dentist" in text || "Sanne" in text)
            // Copying does not dismiss it: it can be copied again.
            assertTrue(has(title))
            click("Dismiss")
            settle()
            assertFalse(all().toString(), has(title) || has("Copy details"))
            assertNull(recorder.read())
        }
        // The next start has nothing to say.
        val next = log(recorder())
        appStage(tick, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look, crashes = next) }) {
            assertFalse(has(title))
        }
    }

    @Test fun `in Dutch, and also for someone who is not logged in`() {
        stopped(Dest.LOGIN)
        val recorder = recorder()
        val crashes = log(recorder)
        val tick = SampleTick("nl", loggedIn = false)
        appStage(tick, lang = "nl", content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look, crashes = crashes) }) {
            assertTrue(all().toString(), has("Tick is de vorige keer onverwacht gestopt.") && has("De details staan alleen op deze telefoon. Kopieer ze om ze door te geven."))
            assertEquals(Dest.LOGIN, recorder.screen)
            click("Details kopiëren")
            assertTrue(copied(), "Screen: login\n" in copied())
            click("Sluiten")
            settle()
            assertFalse(has("Tick is de vorige keer onverwacht gestopt."))
        }
    }

    @Test fun `without a stop there is no bar and the app starts where it always does`() {
        val recorder = recorder()
        val crashes = log(recorder)
        val tick = SampleTick("en")
        appStage(tick, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look, crashes = crashes) }) {
            assertFalse(has(title))
            assertEquals(Dest.TASKS, recorder.screen)
        }
    }

    @Test fun `stopped twice in a row with the same screen open - the next start opens the task list`() {
        stopped(Dest.TODAY, times = 2)
        val recorder = recorder()
        val crashes = log(recorder)
        assertTrue(crashes.state.value.safeStart)
        val tick = SampleTick("en")
        appStage(tick, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look, crashes = crashes) }) {
            assertTrue(has(title))
            assertEquals(Dest.TASKS, recorder.screen)
            // Dismissing the bar does not throw the person back to the screen that stopped.
            click("Dismiss")
            settle()
            assertEquals(Dest.TASKS, recorder.screen)
            // And that screen can still be opened by hand.
            click("Today")
            settle()
            assertEquals(Dest.TODAY, recorder.screen)
        }
    }

    @Test fun `once on a screen, or twice on different screens, starts as always`() {
        stopped(Dest.TODAY)
        stopped("calendar")
        val recorder = recorder()
        val crashes = log(recorder)
        assertFalse(crashes.state.value.safeStart)
        val tick = SampleTick("en")
        appStage(tick, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look, crashes = crashes) }) {
            assertTrue(has(title))
            assertEquals(Dest.TASKS, recorder.screen)
        }
    }

    @Test fun `stopped twice in a row on the start screen itself - the next start opens Today`() {
        for (screen in listOf(Dest.TASKS, Dest.TASKS + "+" + Dest.ADD)) {
            stopped(screen, times = 2)
            val recorder = recorder()
            val crashes = log(recorder)
            assertTrue(crashes.state.value.safeStart)
            val tick = SampleTick("en")
            appStage(tick, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look, crashes = crashes) }) {
                assertTrue(has(title))
                assertEquals("after $screen", Dest.TODAY, recorder.screen)
                // Dismissing the bar does not throw the person back to the screen that stopped.
                click("Dismiss")
                settle()
                assertEquals("after $screen", Dest.TODAY, recorder.screen)
            }
        }
    }

    @Test fun `the shell says which screen is open, and which sheet on top of it`() {
        val recorder = recorder()
        val crashes = log(recorder)
        val tick = SampleTick("en")
        appStage(tick, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look, crashes = crashes) }) {
            click("Calendar")
            settle()
            assertEquals("calendar", recorder.screen)
            click("New task")
            settle()
            // The card for a new task stands in the list, under the Calendar.
            assertEquals(Dest.TASKS + "+" + Dest.ADD, recorder.screen)
        }
    }

    /**
     * The Calendar when what it shows cannot be worked out: here its clock fails, as a sum of the calendar would. The
     * app goes on, the screen says so, and "Try again" reads and adds up anew.
     */
    @Test fun `a Calendar that cannot be worked out says so and tries again`() {
        val recorder = recorder().apply { screen = "calendar" }
        val crashes = log(recorder)
        val tick = SampleTick("en")
        var broken = true
        appStage(
            tick,
            content = {
                CompositionLocalProvider(LocalCrashLog provides crashes, LocalClock provides { if (broken) throw ExceptionInInitializerError(IllegalArgumentException("Dentist with Sanne")) else NOW }) {
                    CalendarScreen()
                }
            },
        ) {
            assertTrue(all().toString(), has("This could not be shown.") && has("Try again"))
            assertFalse(has("January 2030"))
            click("Copy details")
            val text = copied()
            assertTrue(text, "Screen: calendar\n" in text && "java.lang.ExceptionInInitializerError\n" in text && "Caused by: java.lang.IllegalArgumentException\n" in text)
            assertFalse(text, "Dentist" in text)
            // Still broken: it says so again.
            click("Try again")
            settle()
            assertTrue(has("This could not be shown."))
            broken = false
            click("Try again")
            settle()
            assertFalse(all().toString(), has("This could not be shown."))
            assertTrue(all().toString(), has("January 2030") && all().any { it.startsWith("Wednesday 9 January 2030, Today") })
        }
    }
}
