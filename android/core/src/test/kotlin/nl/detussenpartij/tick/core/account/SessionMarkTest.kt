package nl.detussenpartij.tick.core.account

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.core.taskedit.ComposerDraft
import nl.detussenpartij.tick.core.taskedit.ComposerDrafts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** One login, one [SessionMark]: when it begins, goes on and ends, and what is pinned to it. */
class SessionMarkTest {
    private val sam = Account("https://tick.test", "tick_sam", "u1")
    private val alex = Account("https://tick.test", "tick_alex", "u2")

    @After fun clear() = ComposerDrafts.clear()

    @Test fun `the address, the key and the mark change in one step, and between two logins nobody is there`() {
        val store = MemoryAccountStore(sam)
        val sessions = Sessions(store)
        val first = sessions.current()!!
        assertEquals(sam, first.account)
        sessions.end(mayReturn = false)
        assertNull(sessions.current())
        assertNull("the old mark gives no key any more", first.account)
        assertEquals("whose it was is still known", "u1", first.userId)
        val second = sessions.begin(alex)
        assertEquals(alex, second.account)
        assertEquals(alex, store.load())
        assertFalse(first.live)
        assertFalse("a key for a login that is over is not taken", sessions.renew(first, sam.copy(token = "late")))
        assertEquals(alex, store.load())
    }

    @Test fun `a new key for the same person keeps the mark`() {
        val sessions = Sessions(MemoryAccountStore(sam))
        val mark = sessions.current()!!
        assertTrue(sessions.renew(mark, sam.copy(token = "tick_new")))
        assertSame(mark, sessions.current())
        assertEquals("tick_new", mark.account!!.token)
    }

    @Test fun `a login does not end in the middle of what ifLive does`() {
        val sessions = Sessions(MemoryAccountStore(sam))
        val mark = sessions.current()!!
        val busy = CountDownLatch(1)
        val go = CountDownLatch(1)
        val done = AtomicBoolean()
        val seen = AtomicBoolean()
        val work = thread { mark.ifLive { busy.countDown(); go.await(20, TimeUnit.SECONDS); done.set(true) } }
        assertTrue(busy.await(20, TimeUnit.SECONDS))
        val end = thread { sessions.end(mayReturn = false); seen.set(done.get()) }
        go.countDown()
        work.join(20_000)
        end.join(20_000)
        assertTrue("the end waited for it", seen.get())
        assertFalse(mark.ifLive { throw AssertionError("over") })
    }

    @Test fun `work is pinned to the login it began for, on whatever thread it goes on`() = runBlocking {
        val sessions = Sessions(MemoryAccountStore(sam))
        val first = sessions.current()!!
        sessions.work { mark ->
            assertSame(first, mark)
            sessions.end(mayReturn = false)
            sessions.begin(alex)
            assertNull("not the login that is there now", sessions.mark())
            withContext(Dispatchers.IO) {
                assertSame(first, SessionMark.pinned())
                assertNull(sessions.mark())
                assertFalse(SessionMark.guarded { throw AssertionError("written for somebody else") })
            }
        }
        assertNull("the thread is free again", SessionMark.pinned())
        assertEquals("u2", sessions.mark()!!.userId)
    }

    @Test fun `work that starts while nobody is logged in is for nobody`() = runBlocking {
        val sessions = Sessions(MemoryAccountStore(null))
        sessions.work { mark ->
            assertSame(SessionMark.NOBODY, mark)
            sessions.begin(alex)
            assertNull(sessions.mark())
        }
        assertNotNull(sessions.mark())
        Unit
    }

    @Test fun `what is kept in memory is empty in the same step in which the login ends, and late work cannot fill it`() {
        val sessions = Sessions(MemoryAccountStore(sam))
        val value = SessionValue(sessions, "")
        val mark = sessions.current()!!
        assertTrue(value.set(mark, "of Sam"))
        sessions.end(mayReturn = false)
        assertEquals("", value.value)
        sessions.begin(alex)
        assertFalse(value.set(mark, "late"))
        assertFalse(value.update(mark) { it + "late" })
        assertEquals("", value.value)
    }

    @Test fun `a composer that closes after logging out leaves no draft behind, for nobody`() {
        val sessions = Sessions(MemoryAccountStore(sam))
        val mark = sessions.current()!!
        ComposerDrafts.keep(mark, ComposerDraft(title = "Before"))
        sessions.end(mayReturn = false)
        ComposerDrafts.keep(mark, ComposerDraft(title = "After")) // onDispose comes last
        val again = sessions.begin(sam)
        assertNotSame(mark, again)
        assertNull("chosen to log out: also for the same person", ComposerDrafts.take(again))
        ComposerDrafts.keep(again, ComposerDraft(title = "Of Sam"))
        sessions.end(mayReturn = false)
        assertNull(ComposerDrafts.take(sessions.begin(alex)))
    }

    @Test fun `after the server ended a login the draft waits for the same person only`() {
        for (who in listOf(sam.copy(token = "tick_new"), alex)) {
            val sessions = Sessions(MemoryAccountStore(sam))
            val mark = sessions.current()!!
            sessions.end(mayReturn = true)
            ComposerDrafts.keep(mark, ComposerDraft(title = "Half a task"))
            val found = ComposerDrafts.take(sessions.begin(who))
            assertEquals(who.userId, if (who.userId == "u1") "Half a task" else null, found?.title)
        }
    }
}
