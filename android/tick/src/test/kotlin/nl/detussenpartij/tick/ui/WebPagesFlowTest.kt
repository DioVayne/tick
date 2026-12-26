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
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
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
 * The pages of the web app inside the app's own Settings: a row for each page this person has and no other, in the
 * group it belongs to, and the administrator's row, which leaves the app for the browser. What the server said decides, as in the web app's own Settings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WebPagesFlowTest {
    private fun s(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    /** A Tick that opens its pages for the app, and says yes to [flags] besides. */
    private fun tick(lang: String = "en", vararg flags: String) = SampleTick(lang, kind = Account.KIND_APP).also { tick ->
        tick.features.setServerConfig(ServerConfig(flags = (listOf("webLogin") + flags).associateWith { true }))
    }

    private fun group(group: SettingsGroup) = SettingsBlocks.arg(group)

    /** The app's shell with [at] in Settings open. */
    @Composable private fun Settings(tick: SampleTick, at: String) {
        val backStack = remember { BackStack(Screen.Destination(Dest.TODAY)).also { it.push(Screen.Destination(Dest.SETTINGS, at)) } }
        Shell(tick.features, backStack, remember { DrawerState(DrawerValue.Closed) })
    }

    /** What stands where: the group, the row and its second line. */
    private val always = listOf(
        Triple(SettingsGroup.Account, R.string.nat_web_account, R.string.nat_web_account_note),
        Triple(SettingsGroup.Account, R.string.nat_web_data, R.string.nat_web_data_note),
        Triple(SettingsGroup.Advanced, R.string.nat_web_hatrigger, R.string.nat_web_hatrigger_note),
        Triple(SettingsGroup.Advanced, R.string.nat_web_advanced, R.string.nat_web_advanced_note),
    )

    @Test fun `everyone has the account, the backup, Home Assistant and the keys, each in its group`() {
        for (lang in listOf("en", "nl")) for ((group, rows) in always.groupBy { it.first }) {
            val tick = tick(lang)
            appStage(tick, lang, content = { Settings(tick, group(group)) }) {
                for ((_, title, note) in rows) {
                    assertTrue("${s(title)}: ${all()}", canClick(s(title)))
                    assertTrue("the row says what is in it", has(s(note)))
                }
                for (row in listOf(R.string.nat_web_calendar, R.string.nat_web_ai, R.string.nat_web_admin)) assertFalse(s(row), has(s(row)))
            }
        }
    }

    @Test fun `calendars and AI features only when this Tick has them for this person`() {
        val tick = tick("en", "calendarFeeds", "makeSmaller")
        appStage(tick, content = { Settings(tick, group(SettingsGroup.Time)) }) { assertTrue(all().toString(), canClick(s(R.string.nat_web_calendar))) }
        appStage(tick, content = { Settings(tick, group(SettingsGroup.Advanced)) }) {
            assertTrue(all().toString(), canClick(s(R.string.nat_web_ai)))
            assertFalse("not an administrator", has(s(R.string.nat_web_admin)))
        }
    }

    @Test fun `an administrator gets the row that opens this Tick in the browser, and nothing of it opens in the app`() {
        for (lang in listOf("en", "nl")) {
            val tick = tick(lang, "isAdmin")
            appStage(tick, lang, content = { Settings(tick, group(SettingsGroup.Advanced)) }) {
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

    @Test fun `without the server's yes there is no row at all, and no heading without rows`() {
        val tick = SampleTick(kind = Account.KIND_APP)
        appStage(tick, content = { Settings(tick, group(SettingsGroup.Advanced)) }) {
            assertFalse(all().toString(), has(s(R.string.nat_head_links)) || has(s(R.string.nat_web_advanced)))
        }
        appStage(tick, content = { Settings(tick, group(SettingsGroup.Account)) }) { assertFalse(all().toString(), has(s(R.string.nat_web_account))) }
    }
}
