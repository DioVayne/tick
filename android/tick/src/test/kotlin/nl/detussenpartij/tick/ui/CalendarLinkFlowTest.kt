package nl.detussenpartij.tick.ui

import android.app.Application
import nl.detussenpartij.tick.CalendarTick
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.phonecal.PhoneCalFeature
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
import nl.detussenpartij.tick.feature.webpages.WebPagesFeature
import nl.detussenpartij.tick.screenshots.LinkSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Calendars that are in Tick already, as somebody meets them: on the page Calendars of Settings, and on the Calendar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CalendarLinkFlowTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val page = Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Calendars))

    private fun on(sample: LinkSample, screen: Screen.Destination, act: AppStage.(BackStack) -> Unit) = sample.use {
        val stack = BackStack(listOf(tasks, screen))
        appStage(sample.tick, "en", dialogs = true, content = { Shell(sample.tick.features, stack) }) { act(stack) }
    }

    private fun via(sample: LinkSample) = s(R.string.nat_phonecal_via_app, sample.here)

    @Test fun `the page says a calendar is in Tick already, and the window lets this phone send it as well`() {
        val sample = LinkSample { calendars.link(workName, work, device = here, ago = 30 * 60_000L) }
        on(sample, page) {
            val line = s(R.string.nat_phonecal_in, via(sample))
            until("recognised") { all().any { line in it } }
            until("how many") { has(s(R.string.nat_phonecal_in_status_one)) }
            assertTrue("the others are ordinary switches", has("Home") && has("Sports"))
            click("Work")
            until("the window") { has(s(R.string.nat_phonecal_in_title, "Work")) }
            turn(500)
            until("it is still open after turning the phone") { has(s(R.string.nat_phonecal_in_title, "Work")) }
            assertFalse("nothing to take over while the other app is alive", has(s(R.string.nat_phonecal_take)))
            click(s(R.string.nat_phonecal_also))
            until("sent, and said to be there twice") { all().any { s(R.string.nat_phonecal_twice, via(sample)) in it } }
            assertEquals(2, sample.calendars.feeds.size)
            assertEquals("1", sample.prefs().getString("phoneCals", ""))
        }
    }

    @Test fun `opening the page asks the server at most once`() {
        val sample = LinkSample { calendars.link(workName, work, device = "Tablet") }
        on(sample, page) {
            until("recognised") { all().any { s(R.string.nat_phonecal_in, "Tablet") in it } }
            turn(891)
            turn(411)
            assertTrue("${sample.calendars.asked}", sample.calendars.asked.count { it == "POST refresh" } <= 1)
            assertFalse("PUT" in sample.calendars.asked)
        }
    }

    @Test fun `the old app is gone - one tap, and this phone has it`() {
        val sample = LinkSample { calendars.link(workName, work, device = here, ago = 3 * LinkSample.DAY) }
        on(sample, page) {
            until("the warning") { all().any { s(R.string.nat_phonecal_quiet, "3") in it } }
            click(s(R.string.nat_phonecal_take))
            until("taken over") { sample.calendars.feeds.singleOrNull()?.key == CalendarTick.ME }
            until("an ordinary switch that is on") { all().none { s(R.string.nat_phonecal_quiet, "3") in it } }
            assertTrue(sample.calendars.asked.indexOf("PUT") < sample.calendars.asked.indexOfFirst { it.startsWith("DELETE") })
        }
    }

    @Test fun `a Tick that cannot do that - what to do on the page Linked calendars, which then opens`() {
        val sample = LinkSample(unlink = false) { calendars.link(workName, work, device = here, ago = 3 * LinkSample.DAY) }
        on(sample, page) { stack ->
            until("the warning") { all().any { s(R.string.nat_phonecal_quiet, "3") in it } }
            click(s(R.string.nat_phonecal_take))
            until("what to do") { has(s(R.string.nat_phonecal_page_text, "Work", via(sample))) }
            assertFalse("nothing is sent before", "PUT" in sample.calendars.asked)
            click(s(R.string.nat_linked_cal), last = true)
            until("the page") { stack.current != page }
        }
    }

    @Test fun `the names the page uses are those of the features they are of`() {
        assertEquals(WebPagesFeature.WEB, LegacyPhone.WEB)
        assertEquals(WebPagesFeature.SERVER_FLAG, LegacyPhone.WEB_FLAG)
        assertEquals(PhoneCalFeature.id, LegacyPhone.PHONECAL)
    }

    @Test fun `a silent calendar that is not on this phone is named, with the way to unlink it`() {
        val sample = LinkSample { calendars.link("Old work", home.take(1), device = "Tablet", ago = 12 * LinkSample.DAY) }
        on(sample, page) {
            until("named") { all().any { s(R.string.nat_phonecal_stale, "Tablet", "12") in it } }
            assertEquals(1, sample.calendars.feeds.size)
        }
    }

    @Test fun `the Calendar says that one went silent, until somebody leaves it`() {
        val sample = LinkSample { calendars.link("Old work", home.take(1), device = "Tablet", ago = 12 * LinkSample.DAY) }
        on(sample, Screen.Destination("calendar")) { stack ->
            until("the card") { has(s(R.string.nat_phonecal_notice_title)) }
            click(s(R.string.nat_phonecal_look))
            until("Settings") { stack.current == page }
            stack.pop()
            until("back") { has(s(R.string.nat_phonecal_notice_title)) }
            click(s(R.string.nat_phonecal_leave))
            until("gone") { !has(s(R.string.nat_phonecal_notice_title)) }
        }
    }

    @Test fun `the Calendar says that one fell away, and this phone takes it with a tap`() {
        val sample = LinkSample()
        sample.prefs().edit().putString("phoneCalsLinks", """{"links":{"1":{"feed":"gone","name":"Work","device":"Tablet","host":""}}}""").commit()
        on(sample, Screen.Destination("calendar")) {
            until("the card") { has(s(R.string.nat_phonecal_gone, "Work", "Tablet")) || all().any { s(R.string.nat_phonecal_gone, "Work", "Tablet") in it } }
            click(s(R.string.nat_phonecal_use))
            until("from this phone") { sample.calendars.feeds.singleOrNull()?.key == CalendarTick.ME }
            until("said no more") { !has(s(R.string.nat_phonecal_notice_title)) }
        }
    }
}
