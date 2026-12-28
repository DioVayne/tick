package nl.detussenpartij.tick.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Test

/** The time of a screen in a test ([StageTime]). */
class StageTimeTest {
    private val time = StageTime()
    private val log = mutableListOf<String>()
    private val me = Thread.currentThread()

    private fun wait(what: String, ms: Long) = CoroutineScope(time).launch {
        delay(ms)
        log += if (Thread.currentThread() === me) what else "$what, on another thread"
    }

    @Test fun `a test that does not get its turn for a while lets no time go by on the screen`() {
        wait("held", 400)
        Thread.sleep(600)
        time.frame()
        assertEquals("one frame, and not 600 ms", emptyList<String>(), log)
        time.waited(400)
        assertEquals("on the thread of the test", listOf("held"), log)
    }

    @Test fun `what is waited for comes in its order, also what begins on the way, and what was called off does not`() {
        wait("late", 300)
        wait("gone", 200).cancel()
        CoroutineScope(time).launch {
            delay(100)
            delay(100)
            log += "twice"
        }
        time.waited(299)
        assertEquals(listOf("twice"), log)
        time.waited(1)
        assertEquals(listOf("twice", "late"), log)
    }

    @Test fun `a time limit runs with it`() {
        CoroutineScope(time).launch { log += "answer ${withTimeoutOrNull(500) { delay(1_000); 1 }}" }
        time.waited(499)
        assertEquals(emptyList<String>(), log)
        time.waited(1)
        assertEquals(listOf("answer null"), log)
    }
}
