package nl.detussenpartij.tick.core.sync

import android.app.Activity
import android.app.Application
import android.app.job.JobScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.task
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Job 102 and a server in trouble: it leaves the server alone when that asks for it, and does not ask twice what [SendWhileOpen] asks already. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FlushJobTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)
    private val rig = Rig()
    private val start = rig.now

    @After fun tearDown() {
        SyncJobService.flushing = false
        SyncJobs.cancel(app)
    }

    private fun flush() = runBlocking { SyncJobService.flush(rig.engine) {} }

    /** When Android runs the job again after a first run at [from]: 30 s, doubling (s since the start). */
    private fun runs(from: Long = 0) = generateSequence(from to 30L) { (at, wait) -> at + wait to wait * 2 }.map { it.first }

    /** A tick that the server answers with [answer], while the app is not open. */
    private fun ticked(answer: nl.detussenpartij.tick.core.net.HttpResponse) = runBlocking {
        rig.server.put(task("a"))
        rig.repo.refresh()
        rig.server.intercept = { r -> if (r.method == "GET") null else answer }
        rig.repo.setDone("a")
        rig.server.intercept = { null }
        rig.transport.clear()
    }

    @Test fun `a server that says how long to wait is not asked by the job before that, and gets the change after it`() {
        ticked(json("""{"error":"busy"}""", 503, mapOf("retry-after" to listOf("120"))))
        val times = runs().takeWhile { it < 120 }.toList()
        for (s in times) {
            rig.now = start + s * 1000
            val result = flush()
            assertEquals("$s s: ${rig.transport.lines()}", emptyList<String>(), rig.transport.lines())
            assertTrue("$s s: it comes back", SyncJobService.again(result))
        }
        assertEquals("it does not spin", listOf(0L, 30L, 90L), times)
        rig.now = start + runs().first { it >= 120 } * 1000
        assertEquals(SyncResult.Ok, flush())
        assertEquals(1, rig.transport.writes().size)
        assertEquals(0, runBlocking { rig.state() }.waiting)
    }

    @Test fun `too many requests without a time is left alone for the usual wait`() {
        ticked(json("{}", 429))
        rig.now = start + SyncEngine.BACKOFF_MS - 1
        assertEquals(SyncResult.Skipped, flush())
        assertEquals(emptyList<String>(), rig.transport.lines())
        rig.now = start + SyncEngine.BACKOFF_MS
        assertEquals(SyncResult.Ok, flush())
        assertEquals(1, rig.transport.writes().size)
    }

    @Test fun `the user's own refresh does go through, and takes the change along`() {
        ticked(json("{}", 429, mapOf("retry-after" to listOf("600"))))
        assertEquals(SyncResult.Ok, runBlocking { rig.repo.refresh() })
        assertEquals(1, rig.transport.writes().size)
    }

    /** With a screen open [SendWhileOpen] tries every 20 s: the job adds no request to that. */
    @Test fun `server away for two minutes with a screen open, the job asks nothing more`() {
        fun requests(withJob: Boolean): Pair<Int, Long> {
            val rig = Rig()
            val end = start + 5 * 60_000
            val jobs = if (withJob) runs().map { start + it * 1000 }.takeWhile { it <= end }.toMutableList() else mutableListOf()
            fun job(until: Long) {
                while (jobs.isNotEmpty() && jobs.first() <= until && runBlocking { rig.engine.waits() }) {
                    rig.now = maxOf(rig.now, jobs.removeAt(0))
                    runBlocking { SyncJobService.flush(rig.engine) { rig.now += 2_500 } }
                }
            }
            val watcher = SendWhileOpen(app, rig.engine, CoroutineScope(Dispatchers.Unconfined)) { ms ->
                val next = rig.now + ms
                if (next > end) awaitCancellation()
                job(next)
                rig.now = maxOf(rig.now, next)
            }
            watcher.start()
            val screen = Robolectric.buildActivity(Activity::class.java).create().start()
            var asked = 0
            var arrived = -1L
            val server = rig.transport.handler
            rig.transport.handler = { r ->
                if (rig.now - start < 120_000) { asked++; throw java.io.IOException("away") }
                if (arrived < 0) arrived = (rig.now - start) / 1000
                server(r)
            }
            runBlocking { rig.repo.addTask("Milk") }
            screen.stop()
            return asked to arrived
        }
        val without = requests(false)
        val with = requests(true)
        println("server away 2 min, screen open: $without without the job, $with with it (requests, there after s)")
        assertEquals(6, without.first)
        assertEquals(without.first, with.first)
        assertTrue("there after ${with.second} s", with.second in 120..150)
    }

    /** The second try is for a name Android said it could not find a moment before; a job that comes back later has no such answer. */
    @Test fun `with the app closed and the server away, a run that comes back asks once`() {
        runBlocking {
            rig.server.put(task("a"))
            rig.repo.refresh()
            rig.server.offline = true
            rig.repo.setDone("a")
        }
        rig.transport.clear()
        assertEquals(SyncResult.Offline, flush())
        assertEquals("right after the round of the tap: twice", 2, rig.transport.requests.size)
        for (s in listOf(33L, 93L, 213L)) {
            rig.transport.clear()
            rig.now = start + s * 1000
            assertEquals(SyncResult.Offline, flush())
            assertEquals("$s s", 1, rig.transport.requests.size)
        }
        rig.server.offline = false
        assertEquals(SyncResult.Ok, flush())
    }

    /** After a long time without a server the job waits for minutes or hours: what the person ticks now does not wait for that. */
    @Test fun `a tap makes a job that waits for its next try go at once, but not one that is on its way`() {
        SyncJobs.scheduleFlush(app)
        val first = scheduler.getPendingJob(102)!!
        SyncJobs.scheduleFlush(app, soon = true)
        assertSame("planned a moment ago", first, scheduler.getPendingJob(102))
        // It ran, and Android keeps it for the next try.
        SyncJobs.began()
        SyncJobs.scheduleFlush(app, soon = true)
        assertSame("it is sending", first, scheduler.getPendingJob(102))
        SyncJobService.flushing = false
        SyncJobs.scheduleFlush(app)
        assertSame("a round that failed again is no reason", first, scheduler.getPendingJob(102))
        SyncJobs.scheduleFlush(app, soon = true)
        assertNotSame(first, scheduler.getPendingJob(102))
    }
}
