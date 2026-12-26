package nl.detussenpartij.tick.core.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the page host shows, step by step: the screen around the page follows this and nothing else. */
class WebPageStateTest {
    private val link = WebLink.Ok("https://tick.example.com/app-login/${"A".repeat(43)}")

    @Test fun `a link is opened, and the page is shown when it is on screen`() {
        val state = WebPageState()
        assertEquals(WebPhase.LOADING, state.phase)
        assertEquals(link.url, state.link(link))
        assertEquals(WebPhase.LOADING, state.phase)
        state.shown()
        assertEquals(WebPhase.SHOWN, state.phase)
        assertEquals(0, state.attempt)
        assertNull(state.finished)
    }

    @Test fun `no connection, an older login and a refusal each have their own state and open nothing`() {
        for ((result, phase) in listOf(WebLink.Offline to WebPhase.OFFLINE, WebLink.NeedsLogin to WebPhase.NEEDS_LOGIN, WebLink.Failed to WebPhase.FAILED)) {
            val state = WebPageState()
            assertNull(state.link(result))
            assertEquals(phase, state.phase)
        }
    }

    @Test fun `a page that fails to load is never shown as the page`() {
        val state = WebPageState()
        state.link(link)
        state.failed(offline = true)
        assertEquals(WebPhase.OFFLINE, state.phase)
        // The WebView's own error page is "a page on screen" too.
        state.shown()
        assertEquals(WebPhase.OFFLINE, state.phase)
        // A second, vaguer error does not take "needs a connection" away.
        state.failed(offline = false)
        assertEquals(WebPhase.OFFLINE, state.phase)

        state.retry()
        assertEquals(WebPhase.LOADING, state.phase)
        assertEquals(1, state.attempt)
        state.link(link)
        state.failed(offline = false)
        assertEquals(WebPhase.FAILED, state.phase)
        state.retry()
        state.link(link)
        state.shown()
        assertEquals("after Try again the page can be shown again", WebPhase.SHOWN, state.phase)
    }

    @Test fun `a session that ended gets one fresh link by itself, then it stops`() {
        val state = WebPageState()
        state.link(link)
        state.sessionLost()
        assertEquals(WebPhase.LOADING, state.phase)
        assertEquals("a fresh link is asked", 1, state.attempt)
        state.link(link)
        state.sessionLost()
        assertEquals("not a second time: no loop of links", WebPhase.FAILED, state.phase)
        assertEquals(1, state.attempt)
        state.shown()
        assertEquals(WebPhase.FAILED, state.phase)

        // The user's own Try again starts the count anew, and a page that was shown too.
        state.retry()
        state.link(link)
        state.shown()
        state.sessionLost()
        assertEquals(WebPhase.LOADING, state.phase)
        assertEquals(3, state.attempt)
    }

    @Test fun `a page says it is finished once, and nothing changes after that`() {
        val state = WebPageState()
        state.link(link)
        state.shown()
        state.done("logout")
        assertEquals("logout", state.finished)
        state.done("deleted")
        assertEquals("the first word counts", "logout", state.finished)
        state.sessionLost()
        state.failed(offline = true)
        state.crashed()
        assertEquals(WebPhase.SHOWN, state.phase)
        assertEquals(0, state.attempt)
        assertEquals(0, state.generation)

        val closed = WebPageState()
        closed.done(null)
        assertEquals("finished without a reason is finished too", "", closed.finished)
    }

    @Test fun `an older login stays what the screen says, whatever the page host reports`() {
        val state = WebPageState()
        state.link(WebLink.NeedsLogin)
        state.failed(offline = true)
        state.shown()
        assertEquals(WebPhase.NEEDS_LOGIN, state.phase)
    }

    @Test fun `a page host that died is replaced, and Try again uses the new one`() {
        val state = WebPageState()
        state.link(link)
        state.shown()
        state.crashed()
        assertEquals(WebPhase.FAILED, state.phase)
        assertEquals(1, state.generation)
        state.retry()
        assertEquals(WebPhase.LOADING, state.phase)
        assertEquals(1, state.generation)
    }

    @Test fun `a page that starts with something else stays closed until what was asked for is there`() {
        val state = WebPageState(waits = true)
        state.ready()
        assertEquals("nothing is drawn yet", WebPhase.LOADING, state.phase)
        state.link(link)
        state.shown()
        assertEquals("the empty task list is not the page", WebPhase.LOADING, state.phase)
        assertEquals(true, state.drawn)
        state.ready()
        assertEquals(WebPhase.SHOWN, state.phase)

        val broken = WebPageState(waits = true)
        broken.link(link)
        broken.shown()
        broken.failed(offline = true)
        broken.ready()
        assertEquals(WebPhase.OFFLINE, broken.phase)
        broken.retry()
        assertEquals("it starts anew", false, broken.drawn)
    }

    @Test fun `a page that closed itself can be tried again`() {
        val state = WebPageState()
        state.link(link)
        state.done("closed")
        state.retry()
        assertNull(state.finished)
        assertEquals(WebPhase.LOADING, state.phase)
    }
}
