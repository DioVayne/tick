package nl.detussenpartij.tick.core.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A page of the web app's Settings is only shown once it is filled and knows whether there is a connection
 * ([WebHost.SETTINGS_READY]). The page says so itself, so that has to stay as it is in `public/setready.js`,
 * `public/settingsview.js` and `public/index.html`; whoever changes it hears it here. (No JVM test runs the script: that takes a real page.)
 */
class SettingsPageTest {
    private val settings = File("../../public/settingsview.js").readText()
    private val sign = File("../../public/setready.js").readText()
    private val page = File("../../public/index.html").readText()

    private fun body(name: String): String = settings.substringAfter("function $name(").substringBefore("\n}\n")

    /** The app waits for this word (`data-ready="1"` on the page of Settings); without it every page opens seconds later. */
    @Test fun `the page says itself that its block is ready`() {
        for (script in listOf(WebHost.SETTINGS_READY, WebHost.BACKGROUND_READY)) assertTrue("p.dataset.ready==='1'" in script)
        assertTrue("root.dataset.ready = '1';" in sign)
        assertTrue("gone while something is loading", "delete root.dataset.ready;" in sign)
        assertTrue("what failed is ready too", "work.then(done, done);" in sign)
        val build = body("build")
        assertTrue("the sign is on the page with the one block", "S.ready = readySign(root," in build && "return root;" in build)
        assertTrue("S.root.classList.add('set-single')" in body("single") && "S.ready?.check();" in body("single"))
        assertTrue("not before the server has answered", "track('page', Promise.all([reg, fetchSettings(), fetchAccount()])" in settings)
    }

    /** How the app knows such a page from that of an older Tick, for which it must not wait in vain. */
    @Test fun `the page names the script of the sign in its head`() {
        val link = """<link rel="modulepreload" href="/setready.js">"""
        assertTrue(link in page.substringBefore("</head>"))
        for (script in listOf(WebHost.SETTINGS_READY, WebHost.BACKGROUND_READY)) assertTrue("""link[href="/setready.js"]""" in script)
    }

    @Test fun `what the blocks load is counted`() {
        for (part in listOf("calendar", "keys", "account", "accounts")) assertTrue(part, "tracked('$part', async () => {" in settings)
        for (part in listOf("hatrigger", "data")) assertTrue(part, "track('$part', " in settings)
    }

    @Test fun `the page still has what the app looks for`() {
        for (name in listOf("set-single", "set-only", "set-block", "set-body", "set-keys", "set-inline", "set-url", "set-note")) {
            assertTrue("$name in the script", name in WebHost.SETTINGS_READY)
            assertTrue("$name in public/settingsview.js", name in settings)
        }
    }

    /**
     * For a Tick from before the sign (until December 2026) the app reads the page as it was then: the field of the
     * webhook says whether the server answered, and a block that is empty or has the one line it had is not there yet.
     * Nothing in `public/` can hold that any more, so what it leans on is written here; it goes when no such Tick is left.
     */
    @Test fun `the page of an older Tick is still read as before`() {
        for (part in listOf("k=p.querySelector('.set-keys')", "input.set-url[type=url]", "up=!u||!u.disabled?1:n&&n.textContent?0:null", "if(up===null){p.was=b.textContent;return false}", "return p.was!==undefined&&b.textContent!==p.was")) {
            assertTrue(part, part in WebHost.SETTINGS_READY)
        }
        assertTrue("only after the sign, and not while it may still come", WebHost.SETTINGS_READY.indexOf("if(sign)return true;if(wait)return false;") in 0 until WebHost.SETTINGS_READY.indexOf("set-keys"))
    }

    @Test fun `both scripts say nothing of the app or its person to the page`() {
        for (script in listOf(WebHost.SETTINGS_READY, WebHost.BACKGROUND_READY)) {
            for (word in listOf("http", "token", "fetch", "cookie", "localStorage")) assertFalse(word, word in script)
            assertEquals(script.count { it == '{' }, script.count { it == '}' })
            assertEquals(script.count { it == '(' }, script.count { it == ')' })
        }
    }
}
