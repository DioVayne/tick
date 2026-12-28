package nl.detussenpartij.tick

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.ServerError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/** What the server said, in the language of the app (`errorText` in public/i18n.js). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ServerTextTest {
    private fun context(lang: String): Context = RuntimeEnvironment.getApplication().run {
        createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) })
    }

    @Test fun `every error the server knows is said in the language of the app, with what goes in it`() {
        assertTrue("the whole table: ${SERVER_TEXTS.size}", SERVER_TEXTS.size > 100)
        for (lang in listOf("en", "nl")) for ((key, sentence) in SERVER_TEXTS) {
            val vars = sentence.vars.associateWith { "<$it>" }
            val said = context(lang).why(ServerError(key, vars, "the server's own words"))!!
            assertFalse("$lang $key: $said", said == "the server's own words" || "%" in said && "$" in said)
            for (value in vars.values) assertTrue("$lang $key has $value: $said", value in said)
        }
        assertEquals("Type the full email address of the person you want to share with.", context("en").why(ServerError("err.share_email_needed", message = "Vul het hele e-mailadres in.")))
        assertEquals("title is langer dan 500 tekens", context("nl").why(ServerError("err.too_long", mapOf("field" to "title", "max" to "500.0"), "title is longer than 500 characters")))
    }

    @Test fun `the server's own sentence is for what the app does not know`() {
        val nl = context("nl")
        assertEquals("a key of a newer Tick", "Not today", nl.why(ServerError("err.from_a_newer_tick", message = " Not today ")))
        assertEquals("without what goes in it", "too long", nl.why(ServerError("err.too_long", mapOf("field" to "title"), "too long")))
        assertEquals("no key at all", "Bad gateway", nl.why(ServerError(message = "Bad gateway")))
        assertNull(nl.why(ServerError("err.from_a_newer_tick", message = " ")))
        assertNull(nl.why(ServerError.NONE))
        assertEquals("err.from_a_newer_tick", nl.reason(ServerError("err.from_a_newer_tick")))
        assertEquals("", nl.reason(ServerError.NONE))
    }

    @Test fun `what did not happen says why, and what did says nothing`() {
        val en = context("en")
        assertNull(en.trouble(Online.Ok(1), "offline"))
        assertEquals("offline", en.trouble(Online.Offline, "offline"))
        assertEquals("not found", en.trouble(Online.Refused("err.not_found", "niet gevonden"), "offline"))
    }
}
