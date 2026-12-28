package nl.detussenpartij.tick.core.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The page the background photo is chosen on is made out of the web app's own Settings ([WebHost.BACKGROUND_READY]).
 * `public/settingsview.js` may be changed by somebody who does not know of this app: then this says so.
 */
class BackgroundPageTest {
    private val settings = File("../../public/settingsview.js").readText()

    @Test fun `the page still has what the app looks for`() {
        val script = WebHost.BACKGROUND_READY
        assertTrue("the photo is the one picture that is chosen in Settings", settings.split("accept: 'image/").size == 2)
        for (name in listOf("set-single", "set-block", "set-only", "set-only-group", "set-group", "set-body")) {
            assertTrue("$name in the script", name in script)
            assertTrue("$name in public/settingsview.js", name in settings)
        }
    }

    /** The app opens the block of the photo itself. The sign has to hear that, or the page would wait for it in vain. */
    @Test fun `a block that is opened from outside has the sign too`() {
        assertTrue("root.addEventListener('toggle', (e) => {" in settings)
        assertTrue("classList.contains('set-block')) S.ready?.check();" in settings)
        assertTrue("on the way down, a toggle does not bubble", Regex("""S\.ready\?\.check\(\);\n  }, true\);""").containsMatchIn(settings))
        assertTrue("the other block closes, so it is not waited for", "e.open=false" in WebHost.BACKGROUND_READY)
        assertTrue("a sign counts once the photo's block is the one that is shown", "if(b.classList.contains('set-only'))return b.open&&(sign||" in WebHost.BACKGROUND_READY)
    }

    @Test fun `the script says nothing of the app or its person to the page`() {
        for (word in listOf("http", "token", "fetch", "cookie", "localStorage")) assertFalse(word, word in WebHost.BACKGROUND_READY)
    }

    /** When this fails the web app opens the block by itself, and the entry in WebPagesFeature can be a plain one. */
    @Test fun `the web app does not open the block of the photo as a page of its own`() {
        val sections = Regex("""NATIVE_SECTIONS = \[([^\]]*)]""").find(File("../../public/native.js").readText())!!.groupValues[1]
        assertTrue("'account'" in sections)
        assertFalse("'display'" in sections || "'background'" in sections)
    }
}
