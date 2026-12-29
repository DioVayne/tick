package nl.detussenpartij.tick.core.sync

import android.app.Activity
import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.testing.Rig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** When the app syncs by itself: with a screen a full round, started in the background only what the work asks for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncTriggersTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rig = Rig()
    private val triggers = SyncTriggers(app, rig.engine, CoroutineScope(Dispatchers.Unconfined), clock = { rig.now })
    private fun screen() = Robolectric.buildActivity(Activity::class.java).create()
    private fun lines() = rig.transport.lines().also { rig.transport.clear() }

    @After fun clear() = SyncHooks.appFront.clear()

    @Test fun `a start without a screen asks nothing by itself, the 15-minute job one request`() {
        runBlocking { rig.engine.sync(Parts.ALL) } // the phone has the server's settings
        lines()
        triggers.start()
        val start = lines()
        runBlocking { rig.engine.sync(Parts.TASKS) } // what job 101 does
        val job = lines()
        assertEquals("start: $start, job: $job", listOf("GET /api/tasks"), start + job)
    }

    @Test fun `the first screen does the full round, and coming back a minute later too`() {
        var front = 0
        SyncHooks.appFront += { front++ }
        triggers.start()
        lines()
        rig.now += 60_000
        val screen = screen().start()
        assertTrue("GET /api/lists" in lines())
        // A second screen on top is not "coming to the front".
        val second = screen().start()
        second.stop()
        assertEquals(1, front)

        screen.stop()
        rig.now += 10_000
        screen.restart()
        assertEquals("flipping between apps: no second round", emptyList<String>(), lines())
        assertEquals("but the places are looked at", 2, front)
        screen.stop()
        rig.now += 60_000
        screen.restart()
        assertTrue("GET /api/lists" in lines())
        screen.stop()
        rig.now -= 24 * 60 * 60_000L
        screen.restart()
        assertTrue("the clock was set back a day", "GET /api/lists" in lines())
    }
}
