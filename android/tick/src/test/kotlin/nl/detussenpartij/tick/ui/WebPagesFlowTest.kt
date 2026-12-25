package nl.detussenpartij.tick.ui

import android.content.Intent
import android.webkit.WebView
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * "More settings" inside the app's own Settings: the row in the group Manage names the pages this person has, the
 * block behind it has a row for each of them and no other, and the administrator's row leaves the app for the
 * browser. What the server said decides, as in the web app's own Settings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WebPagesFlowTest {
    private fun s(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    /** A Tick that opens its pages for the app, and says yes to [flags] besides. */
    private fun tick(lang: String = "en", vararg flags: String) = SampleTick(lang, kind = Account.KIND_APP).also { tick ->
        tick.features.setServerConfig(ServerConfig(flags = (listOf("webLogin") + flags).associateWith { true }))
    }

    /** The app's shell with Settings open. */
    @Composable private fun Settings(tick: SampleTick) {
        val backStack = remember { BackStack(Screen.Destination(Dest.TODAY)).also { it.push(Screen.Destination(Dest.SETTINGS)) } }
        Shell(tick.features, backStack, remember { DrawerState(DrawerValue.Closed) })
    }

    private val always = listOf(R.string.nat_web_account, R.string.nat_web_data, R.string.nat_web_hatrigger, R.string.nat_web_advanced)

    @Test fun `the row names the pages everyone has, and the block has a row for each of them and no other`() {
        for (lang in listOf("en", "nl")) {
            val tick = tick(lang)
            appStage(tick, lang, content = { Settings(tick) }) {
                assertTrue(all().toString(), has(s(R.string.nat_web_section)))
                assertTrue("the second line says what is behind the row: ${all()}", has(always.joinToString(", ") { s(it) }))
                click(s(R.string.nat_web_section))
                for (row in always) {
                    assertTrue(s(row), canClick(s(row)))
                }
                assertTrue("each row says what is in it", has(s(R.string.nat_web_advanced_note)))
                for (row in listOf(R.string.nat_web_calendar, R.string.nat_web_ai, R.string.nat_web_admin)) assertFalse(s(row), has(s(row)))
            }
        }
    }

    @Test fun `calendars and AI features only when this Tick has them for this person`() {
        val tick = tick("en", "calendarFeeds", "makeSmaller")
        appStage(tick, content = { Settings(tick) }) {
            assertTrue(all().toString(), has("Account and security, Import and backup, Calendars, Home Assistant, Advanced, AI features"))
            click(s(R.string.nat_web_section))
            assertTrue(canClick(s(R.string.nat_web_calendar)))
            assertTrue(canClick(s(R.string.nat_web_ai)))
            assertFalse("not an administrator", has(s(R.string.nat_web_admin)))
        }
    }

    @Test fun `an administrator gets the row that opens this Tick in the browser, and nothing of it opens in the app`() {
        for (lang in listOf("en", "nl")) {
            val tick = tick(lang, "isAdmin")
            appStage(tick, lang, content = { Settings(tick) }) {
                // The administrator's row is not a page: the second line of "More settings" names pages only.
                assertTrue(all().toString(), has(always.joinToString(", ") { s(it) }))
                click(s(R.string.nat_web_section))
                assertTrue("the row says that it leaves the app", has(s(R.string.nat_web_admin_note)))
                click(s(R.string.nat_web_admin))
                val intent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
                assertEquals(Intent.ACTION_VIEW, intent.action)
                assertEquals("the address of this Tick and nothing else", SampleTick.BASE, intent.dataString)
                assertNull("the phone chooses the browser", intent.component)
                assertNull("nothing of the login goes along", intent.extras)
                assertNull("not in a page host", view(WebView::class.java))
            }
        }
    }

    @Test fun `without the server's yes there is no row at all`() {
        val tick = SampleTick(kind = Account.KIND_APP)
        appStage(tick, content = { Settings(tick) }) {
            assertFalse(all().toString(), has(s(R.string.nat_web_section)))
        }
    }
}
