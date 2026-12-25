package nl.detussenpartij.tick.core.crash

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/**
 * What the app keeps of the last time it stopped by itself ([CrashRecorder], [CrashLog]) and what a screen makes of
 * a sum that failed ([Shown]). Without a phone: the recorder only needs a folder.
 */
class CrashRecorderTest {
    private val dir = File(System.getProperty("java.io.tmpdir"), "tick-crash-" + System.nanoTime())
    private val about = CrashAbout("2.0.0-test", 1004, "16", 36, "Google Pixel 6")
    private val at = Instant.parse("2030-01-09T10:15:42.123Z")

    private fun recorder(version: CrashAbout = about) = CrashRecorder({ dir }, version) { at }

    @After fun tidy() {
        dir.deleteRecursively()
    }

    /** An error that quotes what a person typed, as errors do. */
    private fun quoting(): Throwable =
        IllegalStateException("Key \"e:work|Dentist with Sanne|1893492000000\" was already used", IllegalArgumentException("https://tick.example.test/api/tasks key tick_secret sam@example.test"))

    @Test fun `a report says which version stopped on which phone, screen and moment, and where in the code`() {
        val r = recorder()
        r.screen = "calendar"
        r.record(Thread.currentThread(), quoting())
        val report = r.read()!!
        assertEquals("calendar", report.screen)
        assertEquals(1004, report.versionCode)
        assertEquals(1, report.inARow)
        val lines = report.text.lines()
        assertEquals(listOf("Tick 2.0.0-test (1004)", "Android 16 (API 36)", "Phone: Google Pixel 6", "Screen: calendar", "Time: 2030-01-09T10:15:42Z"), lines.take(5))
        assertTrue(report.text, "java.lang.IllegalStateException\n\tat nl.detussenpartij.tick.core.crash.CrashRecorderTest.quoting(CrashRecorderTest.kt:" in report.text)
        assertTrue(report.text, "Caused by: java.lang.IllegalArgumentException\n" in report.text)
    }

    @Test fun `nothing an error says is in the report - no title, no account, no address, no key`() {
        val r = recorder()
        r.record(Thread.currentThread(), quoting())
        val text = r.read()!!.text
        for (secret in listOf("Dentist", "Sanne", "example.test", "tick_secret", "sam@", "https://", "already used", "e:work")) assertFalse(secret, secret in text)
        // The same holds for what a screen copies of an error it caught.
        val caught = r.describe(quoting())
        for (secret in listOf("Dentist", "example.test", "tick_secret")) assertFalse(secret, secret in caught)
        assertTrue(caught, caught.startsWith("Tick 2.0.0-test (1004)\n") && "java.lang.IllegalStateException" in caught)
        // And for the file the app reads its own part from.
        assertFalse(File(dir, CrashRecorder.STATE).readText().contains("Dentist"))
    }

    @Test fun `a long chain of errors and a deep stack are cut short, and an error that causes itself ends`() {
        var deep: Throwable = IllegalStateException("first")
        repeat(20) { deep = RuntimeException("around", deep) }
        val text = CrashText.trace(deep)
        assertEquals(8, Regex("java\\.lang\\.RuntimeException").findAll(text).count())
        fun sink(n: Int): Throwable = if (n == 0) IllegalStateException("deep") else sink(n - 1)
        val trace = CrashText.trace(sink(200))
        assertTrue(trace, trace.lines().count { it.startsWith("\tat ") } == 60 && "more\n" in trace)
        val self = object : RuntimeException("self") { override val cause: Throwable get() = this }
        assertEquals(1, CrashText.trace(self).lines().count { !it.startsWith("\t") && it.isNotEmpty() })
    }

    @Test fun `twice in a row is - the start after a stop stopped with the same screen open too`() {
        // Stops on the calendar; the next start (one count) stops there again.
        recorder().apply { screen = "calendar"; record(Thread.currentThread(), quoting()) }
        var next = recorder()
        assertEquals(1, next.started()!!.inARow)
        assertFalse(next.safeStart(next.read()))
        next.apply { screen = "calendar"; record(Thread.currentThread(), quoting()) }
        next = recorder()
        val twice = next.started()!!
        assertEquals(2, twice.inARow)
        assertTrue(twice.text, "Times in a row on this screen: 2\n" in twice.text)
        assertTrue(next.safeStart(twice))
        // A third time: still in a row.
        next.apply { screen = "calendar"; record(Thread.currentThread(), quoting()) }
        assertEquals(3, recorder().started()!!.inARow)
    }

    @Test fun `another screen, a start that went well in between or another version is not in a row`() {
        recorder().apply { screen = "calendar"; record(Thread.currentThread(), quoting()) }
        // Another screen.
        recorder().apply { started(); screen = "today"; record(Thread.currentThread(), quoting()) }
        assertEquals(1, recorder().read()!!.inARow)
        // Two starts since the stop: the one in between went well.
        recorder().started()
        recorder().apply { started(); screen = "today"; record(Thread.currentThread(), quoting()) }
        assertEquals(1, recorder().read()!!.inARow)
        // The same screen at the very next start, but in a newer version of the app.
        val newer = about.copy(version = "2.0.1", versionCode = 1005)
        recorder(newer).apply { started(); screen = "today"; record(Thread.currentThread(), quoting()) }
        assertEquals(1, recorder(newer).read()!!.inARow)
        // And a report of an older version is no reason to start somewhere else.
        recorder(newer).apply { started(); screen = "today"; record(Thread.currentThread(), quoting()) }
        val report = recorder(newer).read()!!
        assertEquals(2, report.inARow)
        assertTrue(recorder(newer).safeStart(report))
        assertFalse(recorder(about.copy(versionCode = 1006)).safeStart(report))
        assertFalse(recorder().safeStart(null))
    }

    @Test fun `a stop before the app could count its start is in a row too`() {
        recorder().apply { screen = "today"; record(Thread.currentThread(), quoting()) }
        recorder().apply { screen = "today"; record(Thread.currentThread(), quoting()) }
        assertEquals(2, recorder().read()!!.inARow)
    }

    @Test fun `dismissed is gone, and nothing kept is nothing to show`() {
        assertNull(recorder().read())
        assertNull(recorder().started())
        val r = recorder()
        r.record(Thread.currentThread(), quoting())
        assertNotNull(r.read())
        r.dismiss()
        assertNull(r.read())
        assertFalse(File(dir, CrashRecorder.TEXT).exists() || File(dir, CrashRecorder.STATE).exists())
        // Half a report (the text without the app's own part, or the other way round) is none.
        r.record(Thread.currentThread(), quoting())
        File(dir, CrashRecorder.STATE).delete()
        assertNull(r.read())
        r.record(Thread.currentThread(), quoting())
        File(dir, CrashRecorder.TEXT).writeText("")
        assertNull(r.read())
    }

    @Test fun `an error nobody caught is written down and then goes where it went before`() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        val passed = ArrayList<Throwable>()
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, e -> passed += e }
            val r = recorder()
            r.screen = "tasks+task"
            r.install()
            val error = ExceptionInInitializerError(IllegalArgumentException("Syntax error in regexp pattern"))
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), error)
            assertSame(error, passed.single())
            val report = r.read()!!
            assertEquals("tasks+task", report.screen)
            assertTrue(report.text, report.text.contains("java.lang.ExceptionInInitializerError\n") && report.text.contains("Caused by: java.lang.IllegalArgumentException\n"))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test fun `when the report cannot be written the error still goes where it went before`() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        val passed = ArrayList<Throwable>()
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, e -> passed += e }
            // A file where the folder should be, and a folder that cannot even be named.
            dir.parentFile!!.mkdirs()
            dir.writeText("in the way")
            CrashRecorder({ dir }, about).install()
            val error = IllegalStateException("x")
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), error)
            assertSame(error, passed.single())
            dir.delete()
            Thread.setDefaultUncaughtExceptionHandler { _, e -> passed += e }
            CrashRecorder({ error("no folder") }, about).install()
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), error)
            assertEquals(2, passed.size)
            assertNull(CrashRecorder({ error("no folder") }, about).read())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    // ---------- for the screens ----------

    @Test fun `the screens hear of the report once the disk is read, start safely after two in a row, and dismiss it`() {
        recorder().apply { screen = "today"; record(Thread.currentThread(), quoting()) }
        recorder().apply { started(); screen = "today"; record(Thread.currentThread(), quoting()) }
        val r = recorder()
        val log = CrashLog(r, CoroutineScope(Dispatchers.Unconfined))
        val state = log.state.value
        assertTrue(state.loaded && state.safeStart)
        assertEquals(2, state.report!!.inARow)
        log.screen("calendar")
        assertEquals("calendar", r.screen)
        assertTrue(log.describe(quoting()).contains("Screen: calendar\n"))
        log.dismiss()
        // Gone from the screen and from the disk; this start stays the safe one.
        assertEquals(CrashLog.State(loaded = true, report = null, safeStart = true), log.state.value)
        assertNull(r.read())
        // Nothing kept: nothing to show, an ordinary start.
        assertEquals(CrashLog.State(loaded = true), CrashLog(recorder(), CoroutineScope(Dispatchers.Unconfined)).state.value)
    }

    @Test fun `a sum that fails becomes something to show, not the end of the app`() = runBlocking {
        val failing = flow {
            emit(1)
            emit(2)
            throw ExceptionInInitializerError(IllegalArgumentException("pattern"))
        }
        val seen = failing.shown().toList()
        assertEquals(listOf(Shown.Ready(1), Shown.Ready(2)), seen.take(2))
        assertTrue((seen[2] as Shown.Failed).error is ExceptionInInitializerError)
        assertEquals(3, seen.size)
        for (error in listOf(IllegalStateException("x"), NoClassDefFoundError("y"), StackOverflowError())) {
            assertSame(error, (flow<Int> { throw error }.shown().toList().single() as Shown.Failed).error)
        }
        // Running out of memory is not something a screen can go on after.
        assertThrows(OutOfMemoryError::class.java) { runBlocking { flow<Int> { throw OutOfMemoryError() }.shown().toList() } }
        Unit
    }
}
