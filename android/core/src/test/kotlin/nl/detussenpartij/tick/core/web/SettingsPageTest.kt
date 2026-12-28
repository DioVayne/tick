package nl.detussenpartij.tick.core.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A page of the web app's Settings is only shown once it is filled and knows whether there is a connection
 * ([WebHost.SETTINGS_READY]). The app reads that from the page itself, so what it looks at has to stay as it is in
 * `public/settingsview.js`; whoever changes that hears it here. (No JVM test runs the script: that takes a real page.)
 */
class SettingsPageTest {
    private val settings = File("../../public/settingsview.js").readText()
    private val triggers = File("../../public/hatriggersettings.js").readText()

    private fun body(name: String): String = settings.substringAfter("function $name(").substringBefore("\n}\n")

    @Test fun `the page still has what the app looks for`() {
        for (name in listOf("set-single", "set-only", "set-block", "set-body", "set-keys", "set-inline", "set-url", "set-note")) {
            assertTrue("$name in the script", name in WebHost.SETTINGS_READY)
            assertTrue("$name in public/settingsview.js", name in settings)
        }
    }

    @Test fun `the field of the webhook is on every page and says whether the server answered`() {
        assertTrue("the block is not left out for anybody", "      advancedBlock(),\n" in body("build"))
        val block = body("advancedBlock")
        assertTrue("the keys and the webhook in one block", "keys, el(" in block && ", webhook)" in block)
        val webhook = body("paintWebhook")
        assertTrue("off = !S.online" in webhook && "type: 'url', class: 'set-url', inputmode: 'url', autocomplete: 'off', disabled: off" in webhook)
        assertTrue("the line stands right above the field", Regex("""note\(homeNote\(.*\),\n\s*el\('div', \{ class: 'set-inline' }, input""").containsMatchIn(webhook))
        assertTrue("no words while it is loading", "(!S.online ? (S.loaded ? t('set.online_only') : null) : text)" in settings)
    }

    @Test fun `the blocks that ask the server once more are still empty or one line until then`() {
        for (name in listOf("paintCalendar", "paintKeys")) assertTrue(name, "if (!S.loaded) return;" in body(name))
        assertTrue("kit.paint(kit.note(" in triggers)
        assertTrue("its content does not begin with a line of text", "kit.paint(\n    row(" in triggers)
    }

    @Test fun `both scripts wait for the server, and say nothing of the app or its person to the page`() {
        for (script in listOf(WebHost.SETTINGS_READY, WebHost.BACKGROUND_READY)) {
            assertTrue("up===null" in script)
            for (word in listOf("http", "token", "fetch", "cookie", "localStorage")) assertFalse(word, word in script)
            assertEquals(script.count { it == '{' }, script.count { it == '}' })
            assertEquals(script.count { it == '(' }, script.count { it == ')' })
        }
    }
}
