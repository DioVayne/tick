package nl.detussenpartij.tick.core.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where "a web page in the app" may go: the path the app asks for, the address it opens, and what the page host does
 * with every address a page wants. Written as someone would who wants the page host to open another site, or the app
 * to open something that is not a web page at all.
 */
class WebAddressTest {
    private val base = "https://tick.example.com"
    private val token = "A".repeat(43)

    // ---------- the path the app asks for ----------

    @Test fun `a path on the Tick itself may be asked`() {
        for (ok in listOf("/", "/?settings=account", "/?settings=data", "/admin", "/a/b-c_d.html?x=1&y=2#part")) assertTrue(ok, WebAddress.isOwnPath(ok))
    }

    @Test fun `anything that could mean another site is never asked`() {
        val bad = listOf(
            "", " ", "settings", "?settings=account", "#x",
            "//evil.example", "//evil.example/", "///evil.example", "/\\evil.example", "\\\\evil.example", "/\\/evil.example",
            "https://evil.example", "https:evil.example", "https:/evil.example", "HTTPS://evil.example", "javascript:alert(1)", "intent://x#Intent;end",
            "/%2Fevil.example", "/%2fevil.example", "/%5Cevil.example", "/%5cevil.example", "/%252Fevil.example", "/a/%2e%2e/b", "/%2E%2E//evil.example",
            "/../x", "/a/../../x", "/./x", "/a/..", "/a/.",
            "/a b", "/a\tb", "/a\nb", "/a\r\nLocation: https://evil.example", "/\u0000", "/caf\u00e9", "/\u202eevil", "/a\u007f",
            "/" + "a".repeat(400),
        )
        for (path in bad) assertFalse("must be refused: ${path.take(40)}", WebAddress.isOwnPath(path))
    }

    @Test fun `the query may hold what a path may not`() {
        // Behind the question mark nothing is a path any more: an encoded slash there is just a value.
        assertTrue(WebAddress.isOwnPath("/?next=%2Fa"))
        assertFalse("but never a raw backslash or a space", WebAddress.isOwnPath("/?next=\\a"))
    }

    @Test fun `the page is opened with the app marker and the theme of the app`() {
        assertEquals("/?settings=account&app=native&theme=dark", WebAddress.landing("/?settings=account", dark = true))
        assertEquals("/?app=native&theme=light", WebAddress.landing("/", dark = false))
        assertEquals("/admin?app=native&theme=light#users", WebAddress.landing("/admin#users", dark = false))
        assertEquals("/x?a=1&app=native&theme=dark#h?not-a-query", WebAddress.landing("/x?a=1#h?not-a-query", dark = true))
        assertTrue("what was a path of the Tick still is one", WebAddress.isOwnPath(WebAddress.landing("/?settings=data", dark = true)))
    }

    // ---------- whose address is it ----------

    @Test fun `the origin is read in one spelling`() {
        assertEquals("https://tick.example.com", WebAddress.origin("https://tick.example.com"))
        assertEquals("https://tick.example.com", WebAddress.origin("HTTPS://Tick.Example.COM:443/a?b#c"))
        assertEquals("https://tick.example.com:8443", WebAddress.origin("https://tick.example.com:8443/"))
        assertEquals("http://127.0.0.1:8797", WebAddress.origin("http://127.0.0.1:8797/app-done"))
        assertEquals("http://localhost", WebAddress.origin("http://localhost:80"))
        assertEquals("https://[::1]:8443", WebAddress.origin("https://[::1]:8443/x"))
        assertEquals("https://tick.example.com", WebAddress.origin("https://tick.example.com?x=1"))
    }

    @Test fun `an address a browser could read in two ways has no origin`() {
        val bad = listOf(
            "", "tick.example.com", "/login", "//tick.example.com", "ftp://tick.example.com", "file:///data/x", "content://x/y",
            "javascript:alert(1)", "data:text/html,x", "blob:https://tick.example.com/1", "about:blank", "intent://tick.example.com#Intent;scheme=https;end",
            "https://user@tick.example.com", "https://user:pw@tick.example.com", "https://tick.example.com@evil.example", "https://tick.example.com:x@evil.example",
            "https:\\\\tick.example.com", "https://tick.example.com\\@evil.example", "https://evil.example\\.tick.example.com", "https:/tick.example.com", "https:tick.example.com",
            "https://tick.example.com:0", "https://tick.example.com:99999", "https://tick.example.com:80a", "https://", "https:///x",
            "https://tick.example.com\n.evil.example", "https://tick.example.com\u0000.evil.example", "https://tick example.com", " https://tick.example.com",
            "https://tick.example.com%2eevil.example", "https://tick.example.com%00.evil.example",
        )
        for (url in bad) assertNull("no origin: ${url.take(50)}", WebAddress.origin(url))
    }

    @Test fun `only the exact Tick is our own`() {
        for (own in listOf("https://tick.example.com", "https://tick.example.com/", "https://TICK.example.com:443/x?y", "https://tick.example.com/app-done?why=closed")) {
            assertTrue(own, WebAddress.sameOrigin(base, own))
        }
        val others = listOf(
            "http://tick.example.com/", "https://tick.example.com:8443/", "https://tick.example.com.evil.example/", "https://evil.example/tick.example.com",
            "https://xtick.example.com/", "https://example.com/", "https://sub.tick.example.com/", "https://tick.example.com@evil.example/",
            "https://evil.example/?https://tick.example.com/", "https://evil.example/#https://tick.example.com/", "https://tick.example.co/",
            "https://tick\u200b.example.com/", "https://t\u0456ck.example.com/",
        )
        for (other in others) assertFalse(other, WebAddress.sameOrigin(base, other))
        assertFalse("a base that is no address owns nothing", WebAddress.sameOrigin("", "https://tick.example.com/"))
        assertFalse(WebAddress.sameOrigin("tick.example.com", "https://tick.example.com/"))
    }

    // ---------- what the page host does with an address ----------

    @Test fun `pages of the Tick load, the finished address closes, the login page means the session is gone`() {
        assertEquals(WebTarget.OWN, WebAddress.target(base, "https://tick.example.com/?settings=account&app=native"))
        assertEquals(WebTarget.OWN, WebAddress.target(base, "https://tick.example.com/api/export"))
        assertEquals(WebTarget.OWN, WebAddress.target(base, "https://tick.example.com/app-login/$token"))
        assertEquals(WebTarget.DONE, WebAddress.target(base, "https://tick.example.com/app-done?why=closed"))
        assertEquals(WebTarget.DONE, WebAddress.target(base, "https://tick.example.com/app-done"))
        assertEquals(WebTarget.LOGIN, WebAddress.target(base, "https://tick.example.com/login"))
        assertEquals(WebTarget.LOGIN, WebAddress.target(base, "https://tick.example.com/login?next=%2F"))
        // Only the exact paths: a longer one is just a page.
        assertEquals(WebTarget.OWN, WebAddress.target(base, "https://tick.example.com/app-done/x"))
        assertEquals(WebTarget.OWN, WebAddress.target(base, "https://tick.example.com/app-donex"))
        assertEquals(WebTarget.OWN, WebAddress.target(base, "https://tick.example.com/x?/app-done"))
    }

    @Test fun `another site goes to the browser, and its finished address closes nothing`() {
        assertEquals(WebTarget.EXTERNAL, WebAddress.target(base, "https://evil.example/app-done?why=deleted"))
        assertEquals(WebTarget.EXTERNAL, WebAddress.target(base, "https://evil.example/login"))
        assertEquals(WebTarget.EXTERNAL, WebAddress.target(base, "http://tick.example.com/"))
        assertEquals(WebTarget.EXTERNAL, WebAddress.target(base, "https://tick.example.com.evil.example/"))
        assertEquals(WebTarget.EXTERNAL, WebAddress.target(base, "https://www.openstreetmap.org/copyright"))
    }

    @Test fun `everything that is not a plain web address is refused`() {
        val refused = listOf(
            "intent://tick.example.com/#Intent;scheme=https;package=com.evil;end", "intent:#Intent;action=android.intent.action.CALL;end",
            "market://details?id=com.evil", "tel:112", "sms:112", "mailto:sam@example.test", "geo:0,0", "file:///data/data/x/shared_prefs/tick.xml",
            "content://com.android.contacts/contacts", "javascript:alert(document.cookie)", "data:text/html,<script>x</script>", "blob:https://tick.example.com/1",
            "about:blank", "chrome://crash", "ticktodo://open", "android-app://com.evil", "ws://tick.example.com/", "view-source:https://tick.example.com/",
            "https://user:pw@tick.example.com/", "https://tick.example.com\\@evil.example/", "", "tick.example.com",
        )
        for (url in refused) assertEquals(url.take(40), WebTarget.REFUSED, WebAddress.target(base, url))
        assertEquals("intent", WebAddress.scheme("INTENT://x"))
        assertNull(WebAddress.scheme("/login"))
    }

    // ---------- the one-time link ----------

    @Test fun `only a link as the server makes them is opened`() {
        assertTrue(WebAddress.isLoginLink(base, "https://tick.example.com/app-login/$token"))
        assertTrue(WebAddress.isLoginLink("http://127.0.0.1:8797", "http://127.0.0.1:8797/app-login/${"a-_9".repeat(10)}abc"))
        val bad = listOf(
            "https://evil.example/app-login/$token", "http://tick.example.com/app-login/$token", "https://tick.example.com.evil.example/app-login/$token",
            "https://tick.example.com/app-login/", "https://tick.example.com/app-login/short", "https://tick.example.com/app-login/${token}A",
            "https://tick.example.com/app-login/$token/", "https://tick.example.com/app-login/$token?next=https://evil.example", "https://tick.example.com/app-login/$token#x",
            "https://tick.example.com/x/app-login/$token", "https://tick.example.com//app-login/$token", "https://tick.example.com/app-login/${"A".repeat(42)}%",
            "https://tick.example.com/login", "javascript:alert(1)", "intent://tick.example.com/app-login/$token#Intent;end", "/app-login/$token", "",
            "https://user@tick.example.com/app-login/$token",
        )
        for (url in bad) assertFalse(url.take(60), WebAddress.isLoginLink(base, url))
    }

    @Test fun `a link is a secret for a minute, so it never prints`() {
        assertEquals("Ok(***)", WebLink.Ok("https://tick.example.com/app-login/$token").toString())
        assertFalse(token in "${WebLink.Ok("https://tick.example.com/app-login/$token")}")
    }

    // ---------- finished ----------

    @Test fun `the reason of a finished page is one of three words or nothing`() {
        assertEquals("closed", WebAddress.doneReason("https://tick.example.com/app-done?why=closed"))
        assertEquals("logout", WebAddress.doneReason("https://tick.example.com/app-done?x=1&why=logout#h"))
        assertEquals("deleted", WebAddress.doneReason("https://tick.example.com/app-done?why=deleted"))
        for (none in listOf("https://tick.example.com/app-done", "https://tick.example.com/app-done?why=", "https://tick.example.com/app-done?why=wipe-everything",
            "https://tick.example.com/app-done?why=logout%00", "https://tick.example.com/app-done#why=logout", "https://tick.example.com/app-done?xwhy=logout")) {
            assertNull(none, WebAddress.doneReason(none))
        }
        assertTrue(WebAddress.accountMayHaveChanged("logout"))
        assertTrue(WebAddress.accountMayHaveChanged("deleted"))
        assertFalse(WebAddress.accountMayHaveChanged("closed"))
        assertFalse(WebAddress.accountMayHaveChanged(null))
    }
}
