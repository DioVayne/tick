package nl.detussenpartij.tick

import nl.detussenpartij.tick.PairPlan.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What happens with a pairing link (`tick://pair?code=…&base=…&nonce=…`): the rule of the old PairActivity. */
class PairPlanTest {
    private val now = 10_000_000L
    private val here = "https://tick.example"
    private fun link(base: String? = here, nonce: String? = null, code: String? = "abc") =
        "tick://pair?" + listOfNotNull(code?.let { "code=$it" }, base?.let { "base=" + java.net.URLEncoder.encode(it, "UTF-8") }, nonce?.let { "nonce=$it" }).joinToString("&")

    private fun decide(link: String, current: String = here, hasKey: Boolean = false, nonce: String = "", at: Long = 0) =
        PairPlan.decide(link, current, hasKey, nonce, at, now)

    @Test fun `no code, or no address anywhere, is not a link to pair with`() {
        assertEquals(Kind.INVALID, decide("tick://pair").kind)
        assertEquals(Kind.INVALID, decide(link(code = null)).kind)
        assertEquals(Kind.INVALID, decide("https://tick.example/pair?code=abc").kind)
        assertEquals(Kind.INVALID, decide(link(base = null), current = "").kind)
        assertEquals(Kind.INVALID, PairPlan.decide(null, here, false, "", 0, now).kind)
        assertFalse(decide("tick://pair").asks())
    }

    @Test fun `pairing started in this app goes without a question, only while the app has no key`() {
        val step = decide(link(nonce = "s3cret"), nonce = "s3cret", at = now - 60_000)
        assertEquals(Kind.SILENT, step.kind)
        assertEquals("abc", step.code)
        assertEquals(here, step.base)
        assertFalse(step.asks())

        assertEquals("logged in already", Kind.RELINK, decide(link(nonce = "s3cret"), hasKey = true, nonce = "s3cret", at = now - 60_000).kind)
        assertEquals("another secret", Kind.LINK, decide(link(nonce = "guess"), nonce = "s3cret", at = now - 60_000).kind)
        assertEquals("no secret in the link", Kind.LINK, decide(link(), nonce = "s3cret", at = now - 60_000).kind)
        assertEquals("the secret is too old", Kind.LINK, decide(link(nonce = "s3cret"), nonce = "s3cret", at = now - PairNonce.VALID_MS).kind)
        assertEquals("the app never made one", Kind.LINK, decide(link(nonce = "")).kind)
    }

    @Test fun `a link from elsewhere for the same Tick always asks first`() {
        val first = decide(link())
        assertEquals(Kind.LINK, first.kind)
        assertTrue(first.asks())
        assertEquals("tick.example", first.host)
        val again = decide(link(), hasKey = true)
        assertEquals(Kind.RELINK, again.kind)
        assertTrue(again.asks())
        assertEquals("an older web app gives no address: the one the app is on", Kind.RELINK, decide(link(base = null), hasKey = true).kind)
        assertEquals(here, decide(link(base = null), hasKey = true).base)
        assertEquals("the same Tick, written differently", Kind.RELINK, decide(link(base = "https://TICK.example/"), hasKey = true).kind)
    }

    @Test fun `another Tick, or the first one, always asks, whatever secret the link carries`() {
        val new = decide(link(), current = "")
        assertEquals(Kind.NEW, new.kind)
        assertEquals("", new.currentHost)
        assertTrue(new.asks())

        val switch = decide(link(base = "https://other.example", nonce = "s3cret"), hasKey = false, nonce = "s3cret", at = now - 1)
        assertEquals("a link must not send the app to another server without a question", Kind.SWITCH, switch.kind)
        assertEquals("https://other.example", switch.base)
        assertEquals("other.example", switch.host)
        assertEquals("tick.example", switch.currentHost)
        assertTrue(switch.asks())
        assertEquals("another port is another Tick", Kind.SWITCH, decide(link(base = "https://tick.example:8443"), hasKey = true).kind)
        // An address without https is no address (TickAddress): the code is then for the Tick the app is on, never for that one.
        val plain = decide(link(base = "http://tick.example"), hasKey = true)
        assertEquals(Kind.RELINK, plain.kind)
        assertEquals(here, plain.base)
        assertEquals(Kind.INVALID, decide(link(base = "http://other.example"), current = "").kind)
    }

    @Test fun `same origin needs two real addresses`() {
        assertTrue(PairPlan.sameOrigin("https://tick.example", "https://tick.example/"))
        assertFalse(PairPlan.sameOrigin("", "https://tick.example"))
        assertFalse(PairPlan.sameOrigin("https://tick.example", "tick.example"))
        assertFalse(PairPlan.sameOrigin("https://tick.example", null))
    }
}
